package io.github.chochb.hapanel

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream

/**
 * ab 3.4.5b6 (HA-Panel#88): Klassen-Histogramm aus einem HPROF-Heap-Dump (Android-Format von Debug.dumpHprofData,
 * auch das mit hprof-conv gewandelte Standardformat): Anzahl und flache Größe der Objekte je Klasse.
 * Liest die Datei zweimal als Strom (wenig Speicher, auch bei vollem Heap) und behält nur Klassennamen –
 * Zeichenketten-Inhalte (Dashboard, Entitäten, Token) werden übersprungen und nie gelesen.
 */
object HprofHistogram {
    class Row(val name: String, val count: Long, val bytes: Long)
    class Result(val rows: List<Row>, val objects: Long, val bytes: Long)

    /** Heap-Kennung von HEAP_DUMP_INFO ('A' = App; 'Z' Zygote und 'I' Image teilt sich jede App, zählen nicht). */
    private const val HEAP_APP = 'A'.code

    private val PRIM = mapOf(4 to "boolean[]", 5 to "char[]", 6 to "float[]", 7 to "double[]", 8 to "byte[]", 9 to "short[]", 10 to "int[]", 11 to "long[]")
    private fun primSize(t: Int, idSize: Int): Int = when (t) {
        2 -> idSize; 4, 8 -> 1; 5, 9 -> 2; 6, 10 -> 4; 7, 11 -> 8
        else -> throw IllegalStateException("Typ $t")
    }

    fun read(file: File, top: Int = 30): Result {
        // 1. Durchlauf: LOAD_CLASS (Klassenobjekt → Namens-ID)
        val classNameId = HashMap<Long, Long>()
        scan(file) { tag, len, inp, idSize ->
            if (tag == 0x02) {
                inp.readInt(); val cid = id(inp, idSize); inp.readInt(); val nid = id(inp, idSize)
                classNameId[cid] = nid
                skip(inp, len - 8L - 2 * idSize)
            } else skip(inp, len.toLong())
        }
        val wanted = HashSet(classNameId.values)
        val names = HashMap<Long, String>()
        // Zähler je Klassenobjekt bzw. je Grundtyp-Feld: [Anzahl, Bytes]
        val inst = HashMap<Long, LongArray>()
        val prim = HashMap<Int, LongArray>()
        // 2. Durchlauf: nur die Namen der Klassen und die Objekte im App-Heap
        scan(file) { tag, len, inp, idSize ->
            when (tag) {
                0x01 -> {
                    val sid = id(inp, idSize); val n = len - idSize
                    if (sid in wanted) { val b = ByteArray(n); inp.readFully(b); names[sid] = String(b, Charsets.UTF_8) } else skip(inp, n.toLong())
                }
                0x0C, 0x1C -> heap(inp, len.toLong(), idSize, inst, prim)
                else -> skip(inp, len.toLong())
            }
        }
        fun name(cid: Long) = classNameId[cid]?.let { names[it] } ?: "?"
        val rows = ArrayList<Row>()
        for ((cid, v) in inst) rows += Row(name(cid), v[0], v[1])
        for ((t, v) in prim) rows += Row(PRIM[t] ?: "?[]", v[0], v[1])
        rows.sortByDescending { it.bytes }
        return Result(rows.take(top), rows.sumOf { it.count }, rows.sumOf { it.bytes })
    }

    private var curHeap = HEAP_APP

    private fun heap(inp: DataInputStream, len: Long, idSize: Int, inst: HashMap<Long, LongArray>, prim: HashMap<Int, LongArray>) {
        var left = len
        fun take(n: Long) { skip(inp, n); left -= n }
        while (left > 0) {
            val st = inp.readUnsignedByte(); left -= 1
            when (st) {
                0xFF, 0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x90 -> take(idSize.toLong())
                0x01 -> take(2L * idSize)
                0x02, 0x03, 0x08, 0x8E -> take(idSize + 8L)
                0x04, 0x06 -> take(idSize + 4L)
                0xFE -> { curHeap = inp.readInt(); left -= 4; take(idSize.toLong()) }
                0xC3 -> take(idSize + 9L)
                0x20 -> {
                    // Klassenobjekt: id, stack, super, loader, signers, domain, res1, res2, Instanzgröße
                    take(idSize + 4L + 6L * idSize + 4)
                    var n = inp.readUnsignedShort(); left -= 2
                    repeat(n) { inp.readUnsignedShort(); val t = inp.readUnsignedByte(); left -= 3; take(primSize(t, idSize).toLong()) }
                    n = inp.readUnsignedShort(); left -= 2
                    repeat(n) { take(idSize.toLong()); val t = inp.readUnsignedByte(); left -= 1; take(primSize(t, idSize).toLong()) }
                    n = inp.readUnsignedShort(); left -= 2
                    take(n * (idSize + 1L))
                }
                0x21 -> {
                    take(idSize + 4L); val cid = id(inp, idSize); val n = inp.readInt(); left -= idSize + 4
                    take(n.toLong() and 0xFFFFFFFFL)
                    if (curHeap == HEAP_APP) inst.getOrPut(cid) { LongArray(2) }.let { it[0]++; it[1] += n.toLong() }
                }
                0x22 -> {
                    take(idSize + 4L); val n = inp.readInt().toLong() and 0xFFFFFFFFL; val cid = id(inp, idSize); left -= 4 + idSize
                    take(n * idSize)
                    if (curHeap == HEAP_APP) inst.getOrPut(cid) { LongArray(2) }.let { it[0]++; it[1] += n * idSize }
                }
                0x23 -> {
                    take(idSize + 4L); val n = inp.readInt().toLong() and 0xFFFFFFFFL; val t = inp.readUnsignedByte(); left -= 5
                    val b = n * primSize(t, idSize)
                    take(b)
                    if (curHeap == HEAP_APP) prim.getOrPut(t) { LongArray(2) }.let { it[0]++; it[1] += b }
                }
                else -> throw IllegalStateException("Unterdatensatz %x".format(st))
            }
        }
    }

    private fun scan(file: File, onRecord: (tag: Int, len: Int, inp: DataInputStream, idSize: Int) -> Unit) {
        curHeap = HEAP_APP
        DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { inp ->
            while (inp.readUnsignedByte() != 0) { /* Kopf „JAVA PROFILE 1.0.x“ */ }
            val idSize = inp.readInt(); inp.readLong()
            while (true) {
                val tag = try { inp.readUnsignedByte() } catch (_: EOFException) { break }
                inp.readInt()
                onRecord(tag, inp.readInt(), inp, idSize)
            }
        }
    }

    private fun id(inp: DataInputStream, idSize: Int): Long = if (idSize == 8) inp.readLong() else inp.readInt().toLong() and 0xFFFFFFFFL

    private fun skip(inp: DataInputStream, n: Long) {
        var left = n
        while (left > 0) {
            val s = inp.skip(left)
            if (s <= 0) { inp.readByte(); left-- } else left -= s
        }
    }
}
