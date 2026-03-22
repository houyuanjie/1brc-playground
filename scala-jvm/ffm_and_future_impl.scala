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

final class FastTable:
    // 1BRC 最多 10_000 个气象站，16k 容量保证极低碰撞率 + 良好缓存局部性
    private final val CAPACITY = 1 << 14
    private final val MASK     = CAPACITY - 1

    // 并行数组
    private val nameOffsets = new Array[Long](CAPACITY)
    private val nameLengths = new Array[Int](CAPACITY)
    private val minValues   = Array.fill(CAPACITY)(Int.MaxValue)
    private val maxValues   = Array.fill(CAPACITY)(Int.MinValue)
    private val sumValues   = new Array[Long](CAPACITY)
    private val countValues = new Array[Int](CAPACITY)
    private val hashValues  = new Array[Int](CAPACITY)

    // 字节级比较
    private def equals(segment: MemorySegment, off1: Long, off2: Long, len: Int): Boolean =
        var i = 0
        while i < len && segment.get(ValueLayout.JAVA_BYTE, off1 + i) ==
                segment.get(ValueLayout.JAVA_BYTE, off2 + i)
        do i += 1
        i == len

    // Hash 探测
    // 计算初始槽位（扰动高 16 位），线性探测直到命中或遇到空槽
    private def probe(hash: Int, nameOffset: Long, nameLen: Int, segment: MemorySegment): Int =
        var pos = (hash ^ (hash >>> 16)) & MASK
        while nameLengths(pos) != 0 do
            if nameLengths(pos) == nameLen && equals(segment, nameOffsets(pos), nameOffset, nameLen)
            then return pos
            pos = (pos + 1) & MASK
        pos // 空槽位

    // 插入/合并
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
            // 新气象站
            nameOffsets(pos) = nameOffset
            nameLengths(pos) = nameLen
            hashValues(pos) = hash
            minValues(pos) = minV
            maxValues(pos) = maxV
            sumValues(pos) = sumV
            countValues(pos) = countV
        else
            // 已存在，合并统计值
            minValues(pos) = Math.min(minValues(pos), minV)
            maxValues(pos) = Math.max(maxValues(pos), maxV)
            sumValues(pos) += sumV
            countValues(pos) += countV

    // 更新单条温度记录
    def update(segment: MemorySegment, offset: Long, length: Int, hash: Int, value: Int): Unit =
        this.insertOrUpdate(hash, offset, length, value, value, value.toLong, 1, segment)

    // 合并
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

    // 最终输出
    def toResults(segment: MemorySegment): String =
        val entries = mutable.ArrayBuffer.empty[(String, Int, Int, Long, Int)]
        for i <- 0 until CAPACITY do
            if nameLengths(i) > 0 then
                val len   = nameLengths(i)
                val bytes = new Array[Byte](len)
                MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, nameOffsets(i), bytes, 0, len)
                val name = new String(bytes, StandardCharsets.UTF_8)
                entries.addOne((name, minValues(i), maxValues(i), sumValues(i), countValues(i)))

        entries
            .sortBy(_._1)
            .map: (station, minV, maxV, sumV, countV) =>
                val minD  = minV / 10.0
                val maxD  = maxV / 10.0
                val meanD = Math.round(sumV.toDouble / countV).toDouble / 10.0
                f"$station=$minD%.1f/$meanD%.1f/$maxD%.1f"
            .mkString("{", ", ", "}")

// 安全分割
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
            // 保证不截断行
            while end < fileSize && segment.get(ValueLayout.JAVA_BYTE, end) != '\n' do end += 1
            if end < fileSize then end += 1

        chunks.append((start, end - start))
        start = end

    chunks.toSeq

// 处理单个 Chunk
def processChunk(segment: MemorySegment, start: Long, size: Long): FastTable =
    val table  = new FastTable()
    var offset = start
    val end    = start + size

    while offset < end do
        val nameStart = offset
        var hash      = 0

        // 读取站点名并计算哈希
        var b = segment.get(ValueLayout.JAVA_BYTE, offset)
        while b != ';' do
            hash = hash * 31 + (b & 0xff)
            offset += 1
            b = segment.get(ValueLayout.JAVA_BYTE, offset)

        val nameLen = (offset - nameStart).toInt

        // 自定义温度解析，解析为整数
        offset += 1 // 跳过 ';'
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

        // 处理可能的 \r\n
        if b == '\r' then offset += 1
        offset += 1 // 跳过 \n

        // 存入快速表
        table.update(segment, nameStart, nameLen, hash, temp)

    table

// 主程序
@main
def main(measurements_txt_path: String): Unit =
    val parallelism            = sys.runtime.availableProcessors()
    val executorService        = juc.Executors.newFixedThreadPool(parallelism)
    given ec: ExecutionContext = ExecutionContext.fromExecutorService(executorService)

    try
        Using.Manager: use =>
            val file  = use(new RandomAccessFile(measurements_txt_path, "r"))
            val arena = use(Arena.ofAuto())

            val wholeSegment = file.getChannel.map(MapMode.READ_ONLY, 0L, file.length(), arena)
            val chunks       = getSafeChunks(wholeSegment, parallelism)

            // 并行解析每个 Chunk（返回 FastTable）
            val futures = for (start, size) <- chunks yield Future:
                processChunk(wholeSegment, start, size)

            val localTables = Await.result(Future.sequence(futures), Duration.Inf)

            // 合并所有表
            val finalTable = new FastTable()
            for localTable <- localTables do finalTable.mergeFrom(localTable, wholeSegment)

            // 打印结果
            println(finalTable.toResults(wholeSegment))
    catch
        case NonFatal(e) =>
            Console.err.println(s"error: ${e.getMessage}")
            e.printStackTrace(Console.err)
    finally executorService.shutdownNow()
