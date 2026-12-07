package com.nuvio.app.features.livetv.record

/**
 * join.idx (the TV app's format, see its RecordingJoin.kt): where each recorded piece went in
 * the show's joined file(s). Only what the phone needs to read it.
 */
internal class JoinFiles private constructor(val files: List<JoinFile>, val pieces: Map<String, JoinPiece>) {
    data class JoinFile(val no: Int, val onNetwork: Boolean, val done: Boolean, val path: String)
    data class JoinPiece(val file: Int, val offset: Long, val length: Long)

    fun file(no: Int): JoinFile? = files.firstOrNull { it.no == no }

    companion object {
        fun parse(text: String): JoinFiles? {
            val lines = text.lines()
            if (lines.firstOrNull()?.trim() != "NUVIO-JOIN 1") return null
            val files = LinkedHashMap<Int, JoinFile>()
            val pieces = HashMap<String, JoinPiece>()
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                when (f.getOrNull(0)) {
                    "F" -> if (f.size >= 5) f[1].toIntOrNull()?.let { no -> files[no] = JoinFile(no, f[2] == "N", f[3] == "1", f.drop(4).joinToString("\t")) }
                    "P" -> if (f.size >= 5) {
                        val no = f[2].toIntOrNull(); val off = f[3].toLongOrNull(); val len = f[4].toLongOrNull()
                        if (no != null && off != null && len != null) pieces[f[1]] = JoinPiece(no, off, len)
                    }
                }
            }
            return JoinFiles(files.values.toList(), pieces)
        }
    }
}
