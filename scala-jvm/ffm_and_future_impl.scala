package ffm_and_future_impl

import java.io.RandomAccessFile
import java.lang.foreign.{Arena, MemorySegment, ValueLayout}
import java.nio.channels.FileChannel.MapMode
import java.nio.charset.StandardCharsets
import java.util.concurrent as juc
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Using
import scala.util.control.NonFatal

/*
 * 专为 1BRC 设计的轻量级、零锁哈希表
 */
final class FastTable:

    /*
     * 哈希表容量及掩码
     */
    private final val CAPACITY = 1 << 14
    private final val MASK     = CAPACITY - 1

    /*
     * 并行数组（每个字段独立数组）
     */
    private final val nameOffsets = new Array[Long](CAPACITY)
    private final val nameLengths = new Array[Int](CAPACITY)
    private final val minValues   = Array.fill(CAPACITY)(Int.MaxValue)
    private final val maxValues   = Array.fill(CAPACITY)(Int.MinValue)
    private final val sumValues   = new Array[Long](CAPACITY)
    private final val countValues = new Array[Int](CAPACITY)
    private final val hashValues  = new Array[Int](CAPACITY)

    /*
     * 字节级内存比较函数
     * 直接在 MemorySegment 中逐字节比较两个站点名称是否相同
     * 避免任何字符串创建，性能关键路径
     */
    private def equals(segment: MemorySegment, off1: Long, off2: Long, len: Int): Boolean =
        var i = 0
        while i < len && segment.get(ValueLayout.JAVA_BYTE, off1 + i) ==
                segment.get(ValueLayout.JAVA_BYTE, off2 + i)
        do i += 1
        i == len

    /*
     * 线性探测查找槽位
     */
    private def probe(hash: Int, nameOffset: Long, nameLen: Int, segment: MemorySegment): Int =
        // 计算初始位置
        var pos = (hash ^ (hash >>> 16)) & MASK
        // 线性探测直到找到完全相同的名称或空槽
        while nameLengths(pos) != 0 do
            // 名称长度 + 字节内容双重比较，防止哈希碰撞误判
            if nameLengths(pos) == nameLen && equals(segment, nameOffsets(pos), nameOffset, nameLen)
            then return pos
            pos = (pos + 1) & MASK
        pos // 返回空槽位或已匹配位置

    /*
     * 插入或更新气象站统计信息
     */
    private def insertOrUpdate(
        hash: Int,
        nameOffset: Long,
        nameLen: Int,
        minV: Int,
        maxV: Int,
        sumV: Long,
        countV: Int,
        segment: MemorySegment
    ): Unit =
        val pos = probe(hash, nameOffset, nameLen, segment)
        if nameLengths(pos) == 0 then
            // 新气象站：首次记录所有字段
            nameOffsets(pos) = nameOffset
            nameLengths(pos) = nameLen
            hashValues(pos) = hash
            minValues(pos) = minV
            maxValues(pos) = maxV
            sumValues(pos) = sumV
            countValues(pos) = countV
        else
            // 已存在：仅更新统计值
            minValues(pos) = Math.min(minValues(pos), minV)
            maxValues(pos) = Math.max(maxValues(pos), maxV)
            sumValues(pos) += sumV
            countValues(pos) += countV

    /*
     * 单条记录更新：将一条 <站点;温度> 记录直接插入/合并到表中
     */
    def update(segment: MemorySegment, offset: Long, length: Int, hash: Int, value: Int): Unit =
        this.insertOrUpdate(hash, offset, length, value, value, value.toLong, 1, segment)

    /*
     * 多线程合并函数
     * 将另一个 FastTable 的全部有效记录合并到当前表
     * 复用 insertOrUpdate 实现增量聚合
     */
    def mergeFrom(other: FastTable, segment: MemorySegment): Unit =
        for i <- 0 until CAPACITY do
            if other.nameLengths(i) > 0 then
                this.insertOrUpdate(
                  other.hashValues(i),
                  other.nameOffsets(i),
                  other.nameLengths(i),
                  other.minValues(i),
                  other.maxValues(i),
                  other.sumValues(i),
                  other.countValues(i),
                  segment
                )

    /*
     * 生成最终输出字符串
     */
    def toResults(segment: MemorySegment): String =
        val entries = mutable.ArrayBuffer.empty[(String, Int, Int, Long, Int)]
        for i <- 0 until CAPACITY do
            // 收集所有有效记录
            if nameLengths(i) > 0 then
                val len   = nameLengths(i)
                val bytes = new Array[Byte](len)
                MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, nameOffsets(i), bytes, 0, len)
                val name = new String(bytes, StandardCharsets.UTF_8)
                entries.addOne((name, minValues(i), maxValues(i), sumValues(i), countValues(i)))

        entries
            .sortBy(_._1) // 按站点名称字典序排序
            .map: (station, minV, maxV, sumV, countV) =>
                val minD  = minV / 10.0
                val maxD  = maxV / 10.0
                val meanD = Math.round(sumV.toDouble / countV).toDouble / 10.0
                f"$station=$minD%.1f/$meanD%.1f/$maxD%.1f"
            .mkString("{", ", ", "}")

/*
 * 安全分割文件块
 * 保证每个 chunk 边界都在 '\n' 之后，不会截断任何一行数据
 * 每个块大小 ≈ fileSize / parallelism
 */
def getSafeChunks(segment: MemorySegment, parallelism: Int): Seq[(Long, Long)] =
    val fileSize = segment.byteSize()
    if fileSize == 0 then return Seq.empty

    val targetSize = fileSize / parallelism
    val chunks     = mutable.ArrayBuffer[(Long, Long)]()
    var start      = 0L

    while start < fileSize do
        var end = start + targetSize
        if end >= fileSize then end = fileSize
        else
            // 前进到最近的换行符之后
            while end < fileSize && segment.get(ValueLayout.JAVA_BYTE, end) != '\n' do end += 1
            if end < fileSize then end += 1 // 包含换行符

        chunks.append((start, end - start))
        start = end

    chunks.toSeq

/*
 * 单块处理函数（每个 Future 执行）
 */
def processChunk(segment: MemorySegment, start: Long, size: Long): FastTable =
    val table  = new FastTable()
    var offset = start
    val end    = start + size

    while offset < end do
        val nameStart = offset
        var hash      = 0

        // 读取站点名称并同时计算哈希
        var b = segment.get(ValueLayout.JAVA_BYTE, offset)
        while b != ';' do
            hash = hash * 31 + (b & 0xff)
            offset += 1
            b = segment.get(ValueLayout.JAVA_BYTE, offset)

        val nameLen = (offset - nameStart).toInt

        // 跳过分号，解析温度（支持负数和小数点）
        offset += 1
        var temp = 0
        var neg  = false
        b = segment.get(ValueLayout.JAVA_BYTE, offset)

        if b == '-' then
            neg = true
            offset += 1
            b = segment.get(ValueLayout.JAVA_BYTE, offset)

        while b != '\n' && b != '\r' && offset < end do
            if b != '.' then temp = temp * 10 + (b - '0')
            offset += 1
            if offset < end then b = segment.get(ValueLayout.JAVA_BYTE, offset)

        if neg then temp = -temp

        // 处理可能的 Windows \r\n
        if b == '\r' then offset += 1
        offset += 1 // 跳过 \n

        table.update(segment, nameStart, nameLen, hash, temp)

    table

/*
 * 主程序入口
 */
@main
def main(measurements_txt_path: String): Unit =
    val parallelism            = sys.runtime.availableProcessors()
    val executorService        = juc.Executors.newFixedThreadPool(parallelism)
    given ec: ExecutionContext = ExecutionContext.fromExecutorService(executorService)

    try
        Using.Manager: use =>
            // 自动关闭 RandomAccessFile 和 Arena
            val file  = use(new RandomAccessFile(measurements_txt_path, "r"))
            val arena = use(Arena.ofAuto())

            // 将整个文件映射为 MemorySegment（零拷贝）
            val wholeSegment = file.getChannel.map(MapMode.READ_ONLY, 0L, file.length(), arena)
            // 按 CPU 核心数安全分割块
            val chunks = getSafeChunks(wholeSegment, parallelism)

            // 并行解析每个文件块
            val futures = for (start, size) <- chunks yield Future:
                processChunk(wholeSegment, start, size)

            val localTables = Await.result(Future.sequence(futures), Duration.Inf)

            // 合并所有局部结果
            val finalTable = new FastTable()
            for localTable <- localTables do finalTable.mergeFrom(localTable, wholeSegment)

            // 输出最终结果
            println(finalTable.toResults(wholeSegment))
    catch
        case NonFatal(e) =>
            Console.err.println(s"error: ${e.getMessage}")
            e.printStackTrace(Console.err)
    finally executorService.shutdownNow()
