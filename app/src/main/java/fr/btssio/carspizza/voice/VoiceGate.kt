package fr.btssio.carspizza.voice

/**
 * Filtre de silence pour l'écoute permanente : n'envoie à Gemini que les moments où quelqu'un parle
 * (plus une courte mémoire avant, pour ne pas couper le début des mots, et une traîne après).
 * Sans lui, un micro ouvert toute la journée enverrait des heures de silence.
 *
 * Pas de dépendance Android : testé en JVM. À utiliser depuis un seul thread.
 */
class VoiceGate(
    private val threshold: Float = 0.03f,
    private val preRollChunks: Int = 5,
    private val hangoverChunks: Int = 15,
) {
    /** [chunks] : morceaux à envoyer, dans l'ordre. [streamEnded] : la voix vient de s'arrêter. */
    class Result(val chunks: List<ByteArray>, val streamEnded: Boolean)

    private val preRoll = ArrayDeque<ByteArray>()
    private var open = false
    private var hangover = 0

    /** [pcm] est réutilisé par l'appelant : on en garde une copie de [length] octets. */
    fun process(pcm: ByteArray, length: Int, level: Float): Result {
        val chunk = pcm.copyOf(length)
        if (level >= threshold) {
            val out = ArrayList<ByteArray>()
            if (!open) {
                out.addAll(preRoll)
                preRoll.clear()
                open = true
            }
            out.add(chunk)
            hangover = hangoverChunks
            return Result(out, false)
        }
        if (open) {
            hangover--
            if (hangover > 0) return Result(listOf(chunk), false)
            open = false
            return Result(listOf(chunk), true)
        }
        preRoll.addLast(chunk)
        while (preRoll.size > preRollChunks) preRoll.removeFirst()
        return Result(emptyList(), false)
    }
}
