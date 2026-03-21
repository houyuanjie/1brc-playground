package juc_and_future_impl

import java.io.RandomAccessFile
import java.lang.foreign.{Arena, MemorySegment, ValueLayout}
import java.nio.channels.FileChannel.MapMode
import java.nio.charset.StandardCharsets
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Using
import scala.util.control.NonFatal

final case class Accumulation(min: Double, max: Double, sum: Double, count: Int):
    def update(value: Double): Accumulation =
        Accumulation(
          Math.min(min, value),
          Math.max(max, value),
          sum + value,
          count + 1
        )

    def merge(other: Accumulation): Accumulation =
        Accumulation(
          Math.min(min, other.min),
          Math.max(max, other.max),
          sum + other.sum,
          count + other.count
        )

object Accumulation:
    def apply(value: Double): Accumulation = Accumulation(value, value, value, 1)

def getSafeChunks(file: RandomAccessFile, parallelism: Int): Seq[(Long, Long)] =
    val fileSize = file.length()
    if fileSize == 0 then return Seq.empty

    val maxChunkSize = 512L * 1024 * 1024
    val targetSize   = Math.max(1L, Math.min(fileSize / parallelism, maxChunkSize))

    val chunks = mutable.ArrayBuffer[(Long, Long)]()
    var start  = 0L
    while start < fileSize do
        var end = start + targetSize
        if end >= fileSize then end = fileSize
        else
            file.seek(end)
            var found = false
            while !found && end < fileSize do
                val b = file.readByte()
                end += 1
                if b == '\n' then found = true

        chunks.append((start, end - start))
        start = end

    chunks.toSeq

def processChunk(
    wholeSegment: MemorySegment,
    start: Long,
    size: Long
): mutable.Map[String, Accumulation] =
    val chunkSegment = wholeSegment.asSlice(start, size)
    val localMap     = mutable.Map.empty[String, Accumulation]
    val lineBytes    = new Array[Byte](256)

    def processCurrentLine(linePos: Int): Unit =
        if linePos > 0 then
            val line = new String(lineBytes, 0, linePos, StandardCharsets.UTF_8)
            val sep  = line.indexOf(';')
            if sep != -1 then
                val station = line.substring(0, sep)
                val value   = line.substring(sep + 1).toDouble
                localMap.updateWith(station):
                    case Some(acc) => Some(acc.update(value))
                    case None      => Some(Accumulation(value))

    var linePos = 0
    var offset  = 0L

    while offset < size do
        val b = chunkSegment.get(ValueLayout.JAVA_BYTE, offset)
        offset += 1

        if b == '\n' then
            processCurrentLine(linePos)
            linePos = 0
        else if b != '\r' then
            if linePos < 256 then
                lineBytes(linePos) = b
                linePos += 1

    processCurrentLine(linePos)
    localMap

@main
def main(measurements_txt_path: String): Unit =
    val parallelism = sys.runtime.availableProcessors()

    val executorService        = java.util.concurrent.Executors.newFixedThreadPool(parallelism)
    given ec: ExecutionContext = ExecutionContext.fromExecutorService(executorService)

    try
        Using(new RandomAccessFile(measurements_txt_path, "r")): file =>
            Using(Arena.ofAuto()): arena =>
                val wholeSegment = file.getChannel.map(MapMode.READ_ONLY, 0L, file.length(), arena)

                val chunks  = getSafeChunks(file, parallelism)
                val futures = for (start, size) <- chunks yield Future:
                    processChunk(wholeSegment, start, size)

                val localMaps = Await.result(Future.sequence(futures), Duration.Inf)
                val mergedMap = localMaps match
                    case Nil => mutable.Map.empty[String, Accumulation]
                    case _   =>
                        localMaps.reduceLeft: (accMap, nextMap) =>
                            nextMap.foreach: (station, nextAcc) =>
                                accMap.updateWith(station):
                                    case Some(acc) => Some(acc.merge(nextAcc))
                                    case None      => Some(nextAcc)
                            accMap

                val results = mergedMap.toSeq
                    .sortBy: (station, _) =>
                        station
                    .map: (station, acc) =>
                        val mean = acc.sum / acc.count
                        f"${station}=${acc.min}%.1f/${mean}%.1f/${acc.max}%.1f"
                    .mkString("{", ", ", "}")
                println(results)
    catch
        case NonFatal(e) =>
            Console.err.println(s"error: ${e.getMessage}")
            e.printStackTrace(Console.err)
    finally executorService.shutdownNow()
