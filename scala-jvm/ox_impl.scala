package ox_impl

import ox.flow.Flow

import java.nio.file.Paths
import scala.collection.concurrent.TrieMap

final class Accumulation(var min: Double, var max: Double, var sum: Double, var count: Int):
    def update(value: Double): Accumulation =
        min = Math.min(min, value)
        max = Math.max(max, value)
        sum += value
        count += 1
        this

// TODO: 优化性能
@main
def main(measurements_txt_path: String): Unit =
    val file       = Paths.get(measurements_txt_path)
    val aggregator = TrieMap[String, Accumulation]()

    Flow.fromFile(file)
        .linesUtf8
        .mapPar(sys.runtime.availableProcessors()): line =>
            val sep     = line.indexOf(';')
            val station = line.substring(0, sep)
            val value   = line.substring(sep + 1).toDouble
            aggregator.updateWith(station):
                case Some(old) => Some(old.update(value))
                case None      => Some(Accumulation(value, value, value, 1))
        .runDrain()

    val results = aggregator.toSeq
        .sortBy: (station, _) =>
            station
        .map: (station, acc) =>
            val mean = acc.sum / acc.count
            f"${station}=${acc.min}%.1f/${mean}%.1f/${acc.max}%.1f"
        .mkString("{", ", ", "}")
    println(results)
