package fr.btssio.carspizza.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.btssio.carspizza.CarsPizzaApp
import fr.btssio.carspizza.data.ConfirmResult
import fr.btssio.carspizza.data.DraftOrder
import fr.btssio.carspizza.data.Pizza
import fr.btssio.carspizza.data.TicketStatus
import fr.btssio.carspizza.data.TicketWithDetails
import fr.btssio.carspizza.voice.AudioCapture
import fr.btssio.carspizza.voice.AudioPlayer
import fr.btssio.carspizza.voice.CommandParser
import fr.btssio.carspizza.voice.ControlIntent
import fr.btssio.carspizza.voice.ControlIntents
import fr.btssio.carspizza.voice.GeminiLiveClient
import fr.btssio.carspizza.voice.MenuEntry
import fr.btssio.carspizza.voice.OrderTools
import fr.btssio.carspizza.voice.ScreenView
import fr.btssio.carspizza.voice.SpeechManager
import fr.btssio.carspizza.voice.SpeechOutput
import fr.btssio.carspizza.voice.SpokenReplies
import fr.btssio.carspizza.voice.ToolCall
import fr.btssio.carspizza.voice.ToolExecutor
import fr.btssio.carspizza.voice.ToolResult
import fr.btssio.carspizza.voice.VoiceCommand
import fr.btssio.carspizza.voice.VoiceGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class VoiceState { IDLE, CONNECTING, LISTENING, PROCESSING }

/** Moteur vocal utilisé : Gemini Live (clé API requise) ou la reconnaissance vocale d'Android. */
enum class VoiceEngine { GEMINI, ANDROID }

data class HandsFreeState(
    val voiceState: VoiceState = VoiceState.IDLE,
    val engine: VoiceEngine = VoiceEngine.GEMINI,
    val level: Float = 0f,
    /** Ce que l'employé est en train de dire. */
    val partialText: String = "",
    val lastHeard: String = "",
    val lastReply: String = "",
    val error: String? = null,
    val micLabel: String = "",
    val needsMicPermission: Boolean = false,
    val view: ScreenView = ScreenView.ORDER,
)

/**
 * Cerveau de l'appli mains libres. L'écran n'a aucune interaction : le micro s'ouvre au démarrage,
 * reste ouvert tant que l'appli est devant, et se reconnecte tout seul après une coupure.
 * Tout (commande, tickets, menu, écrans) passe par [ToolExecutor].
 */
class HandsFreeViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as CarsPizzaApp).repository
    private val settings = (app as CarsPizzaApp).settings
    private val tts = SpeechOutput(app)

    private val _ui = MutableStateFlow(HandsFreeState())
    val uiState: StateFlow<HandsFreeState> = _ui.asStateFlow()

    private val executor = ToolExecutor(repo, ::showScreen)

    /** Commande en cours de dictée (en mémoire tant qu'elle n'est pas validée). */
    val draft: StateFlow<DraftOrder> = repo.draft

    /** Tickets à préparer, du plus ancien au plus récent. */
    val activeTickets: StateFlow<List<TicketWithDetails>> =
        repo.tickets
            .map { list ->
                list.filter { it.ticket.status == TicketStatus.PENDING || it.ticket.status == TicketStatus.PREPARING }
                    .sortedBy { it.ticket.createdAtMillis }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Derniers tickets terminés ou annulés. */
    val history: StateFlow<List<TicketWithDetails>> =
        repo.tickets
            .map { list ->
                list.filter { it.ticket.status == TicketStatus.COMPLETED || it.ticket.status == TicketStatus.CANCELLED }
                    .sortedByDescending { it.ticket.createdAtMillis }
                    .take(10)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val menu: StateFlow<List<Pizza>> =
        repo.pizzas.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Cycle de vie : le micro suit l'appli ------------------------------------------------

    private var foreground = false
    private var micGranted = false
    private var geminiBroken = false
    private var announcedReady = false
    private var lastSpokenError: String? = null
    private var retryJob: Job? = null
    private var retryAttempts = 0
    private var viewJob: Job? = null

    /** Ordre en attente d'un « oui » (mode de repli : Gemini gère les confirmations lui-même). */
    private class Pending(val action: suspend () -> String)

    private var pending: Pending? = null

    /** [asked] : vrai quand c'est la réponse à la demande d'autorisation du système. */
    fun onMicPermission(granted: Boolean, asked: Boolean = false) {
        micGranted = granted
        _ui.update { it.copy(needsMicPermission = !granted) }
        if (granted) {
            maybeStart()
        } else if (asked) {
            reportError("Micro non autorisé : autorisez le micro dans les réglages d'Android.")
        }
    }

    fun onForeground() {
        foreground = true
        maybeStart()
    }

    fun onBackground() {
        foreground = false
        retryJob?.cancel()
        retryJob = null
        androidLoop = false
        speech.destroy()
        tts.stop()
        endSession(null, restart = false)
    }

    private fun maybeStart() {
        if (!foreground || !micGranted) return
        if (_ui.value.voiceState != VoiceState.IDLE || androidLoop || retryJob?.isActive == true) return
        start()
    }

    private fun start() {
        if (!foreground || !micGranted) return
        val key = settings.geminiApiKey
        if (settings.useGemini && key.isNotBlank() && !geminiBroken) startGemini(key) else startAndroidLoop()
    }

    private fun scheduleRestart(afterError: Boolean) {
        retryJob?.cancel()
        val wait = if (afterError) minOf(1_000L shl retryAttempts.coerceAtMost(5), 30_000L) else 500L
        if (afterError) retryAttempts++
        retryJob = viewModelScope.launch {
            delay(wait)
            retryJob = null
            start()
        }
    }

    // ---- Moteur Android (repli, écoute en boucle) --------------------------------------------

    private var androidLoop = false
    private var androidErrors = 0

    private val androidCallbacks = object : SpeechManager.Callbacks {
        override fun onListening() {
            _ui.update { it.copy(voiceState = VoiceState.LISTENING, partialText = "", error = null) }
            announceReady()
        }

        override fun onLevel(level: Float) = _ui.update { it.copy(level = level) }

        override fun onPartial(text: String) = _ui.update { it.copy(partialText = text) }

        override fun onProcessing() = _ui.update { it.copy(voiceState = VoiceState.PROCESSING, level = 0f) }

        override fun onResults(alternatives: List<String>) {
            _ui.update { it.copy(partialText = "", level = 0f) }
            handleUtterance(alternatives)
        }

        override fun onError(message: String, silent: Boolean) {
            _ui.update { it.copy(voiceState = VoiceState.IDLE, partialText = "", level = 0f) }
            if (silent) {
                resumeAndroid(200)
            } else {
                androidErrors++
                reportError(message)
                resumeAndroid(minOf(1_000L * androidErrors, 10_000L))
            }
        }
    }

    private val speech = SpeechManager(app, androidCallbacks)

    private fun startAndroidLoop() {
        if (!speech.isAvailable) {
            reportError("Aucun moteur vocal disponible : ajoutez une clé Gemini ou installez la reconnaissance vocale Google.")
            return
        }
        androidLoop = true
        _ui.update { it.copy(engine = VoiceEngine.ANDROID, micLabel = "") }
        listenAndroid()
    }

    private fun listenAndroid() {
        if (androidLoop && foreground) speech.start()
    }

    private fun resumeAndroid(afterMs: Long = 0) {
        viewModelScope.launch {
            if (afterMs > 0) delay(afterMs)
            _ui.update { it.copy(voiceState = VoiceState.IDLE) }
            listenAndroid()
        }
    }

    private fun handleUtterance(alternatives: List<String>) {
        viewModelScope.launch {
            _ui.update { it.copy(lastHeard = alternatives.first(), voiceState = VoiceState.PROCESSING) }
            androidErrors = 0
            val reply = try {
                handleLocal(alternatives)
            } catch (e: Exception) {
                "L'opération a échoué."
            }
            if (reply.isNotBlank()) {
                _ui.update { it.copy(lastReply = reply) }
                // La reconnaissance ne reprend qu'une fois la voix terminée, pour ne pas s'entendre elle-même.
                tts.speak(reply) { resumeAndroid() }
            } else {
                resumeAndroid()
            }
        }
    }

    /** Analyse locale d'une phrase (sans Gemini) : ordres de gestion d'abord, puis dictée de pizzas. */
    private suspend fun handleLocal(alternatives: List<String>): String {
        pending?.let { waiting ->
            pending = null
            val intents = alternatives.mapNotNull { ControlIntents.parse(it) }
            if (ControlIntent.Yes in intents) return waiting.action()
            if (ControlIntent.No in intents) return "D'accord, je ne touche à rien."
        }

        val intent = alternatives.firstNotNullOfOrNull { ControlIntents.parse(it) }
        if (intent != null) return runIntent(intent)

        val parser = CommandParser(repo.availablePizzas().map { MenuEntry(it.id, it.name) })
        showScreen(ScreenView.ORDER)
        return executeLocal(parser.parseBest(alternatives), alternatives.first())
    }

    private suspend fun runIntent(intent: ControlIntent): String = when (intent) {
        ControlIntent.ListOrders -> {
            showScreen(ScreenView.ORDER)
            SpokenReplies.orders(tool(OrderTools.LIST_ORDERS))
        }
        is ControlIntent.Show -> {
            showScreen(intent.view)
            when (intent.view) {
                ScreenView.ORDER -> "Voici la commande."
                ScreenView.MENU -> "Voici le menu."
                ScreenView.HISTORY -> "Voici l'historique."
            }
        }
        is ControlIntent.Start -> SpokenReplies.status(statusTool("start", intent.ticket))
        is ControlIntent.Complete -> SpokenReplies.status(statusTool("complete", intent.ticket))
        is ControlIntent.CancelTicket -> {
            val answer = statusTool("cancel", intent.ticket)
            if (answer.optString("status") == "confirmation_required") {
                pending = Pending { SpokenReplies.status(statusTool("cancel", intent.ticket, confirmed = true)) }
                "Annuler le ticket ${intent.ticket} ? Dites oui pour confirmer."
            } else {
                SpokenReplies.status(answer)
            }
        }
        is ControlIntent.SoldOut -> SpokenReplies.availability(
            tool(OrderTools.SET_AVAILABILITY, JSONObject().put("pizza", intent.pizza).put("available", false))
        )
        is ControlIntent.BackInStock -> SpokenReplies.availability(
            tool(OrderTools.SET_AVAILABILITY, JSONObject().put("pizza", intent.pizza).put("available", true))
        )
        ControlIntent.ReadMenu -> SpokenReplies.menu(tool(OrderTools.READ_MENU))
        ControlIntent.DaySummary -> SpokenReplies.summary(tool(OrderTools.DAY_SUMMARY))
        // « oui » / « non » sans rien à confirmer : du bruit.
        ControlIntent.Yes, ControlIntent.No -> ""
    }

    private suspend fun tool(name: String, args: JSONObject = JSONObject()): JSONObject =
        executor.run(ToolCall("local", name, args))

    private suspend fun statusTool(action: String, ticket: Int?, confirmed: Boolean = false): JSONObject {
        val args = JSONObject().put("action", action).put("confirmed", confirmed)
        if (ticket != null) args.put("ticket_number", ticket)
        return tool(OrderTools.UPDATE_STATUS, args)
    }

    private suspend fun executeLocal(commands: List<VoiceCommand>, heard: String): String {
        val looksLikeOrder = CommandParser.looksLikeOrder(heard)
        // Écoute permanente : on ne répond pas au bruit ambiant.
        if (commands.isEmpty()) return if (looksLikeOrder) "Je n'ai pas compris." else ""
        if (commands.all { it is VoiceCommand.Unknown } && !looksLikeOrder) return ""

        val replies = mutableListOf<String>()
        var orderChanged = false
        var finished = false

        for (command in commands) {
            when (command) {
                is VoiceCommand.Add -> {
                    if (repo.addToDraft(command.itemId, command.quantity)) {
                        orderChanged = true
                        replies += "J'ajoute ${command.quantity} ${command.itemName}."
                    } else {
                        replies += "${command.itemName} n'est plus disponible."
                    }
                }
                is VoiceCommand.Remove -> {
                    val removed = repo.removeFromDraft(command.itemId, command.quantity)
                    if (removed > 0) {
                        orderChanged = true
                        replies += "Je retire $removed ${command.itemName}."
                    } else {
                        replies += "${command.itemName} n'est pas dans la commande."
                    }
                }
                is VoiceCommand.Ambiguous -> replies += "Précisez : ${command.options.joinToString(" ou ")} ?"
                is VoiceCommand.Unknown -> replies += "Je n'ai pas compris « ${command.heard} »."
                VoiceCommand.ReadBack -> replies += readBack()
                VoiceCommand.Confirm -> {
                    when (val result = repo.confirmDraft()) {
                        // Une commande vide validée par erreur (bruit) : on reste silencieux.
                        ConfirmResult.Empty -> Unit
                        is ConfirmResult.Confirmed -> {
                            finished = true
                            replies += "Ticket numéro ${result.shortNumber} validé. Total : ${Format.price(result.totalCents)}."
                        }
                        is ConfirmResult.Failed ->
                            replies += "Impossible d'enregistrer le ticket. La commande est conservée, réessayez."
                    }
                }
                VoiceCommand.CancelOrder -> {
                    finished = true
                    replies += if (repo.cancelDraft()) "Commande annulée." else "Il n'y a rien à annuler."
                }
            }
        }

        if (orderChanged && !finished) {
            val current = repo.currentDraft()
            if (!current.isEmpty) replies += "Total : ${Format.price(current.totalCents)}."
        }
        return replies.joinToString(" ")
    }

    private fun readBack(): String {
        val current = repo.currentDraft()
        if (current.isEmpty) return "La commande est vide."
        val items = current.lines.joinToString(", ") { "${it.quantity} ${it.name}" }
        return "Vous avez : $items. Total : ${Format.price(current.totalCents)}."
    }

    // ---- Session Gemini Live (écoute permanente) ---------------------------------------------

    @Volatile private var client: GeminiLiveClient? = null
    @Volatile private var player: AudioPlayer? = null
    private var capture: AudioCapture? = null

    /** Identifie la session en cours : les callbacks d'une session terminée sont ignorés. */
    private var sessionId = 0
    private val inputBuffer = StringBuilder()
    private val outputBuffer = StringBuilder()

    private fun startGemini(key: String) {
        val id = ++sessionId
        inputBuffer.clear()
        outputBuffer.clear()
        _ui.update { it.copy(voiceState = VoiceState.CONNECTING, engine = VoiceEngine.GEMINI, partialText = "") }
        viewModelScope.launch {
            // Le menu actuel (pizzas disponibles, prix) est envoyé au modèle à chaque session.
            val menuLines = repo.availablePizzas().map { "- ${it.name} (${Format.price(it.priceCents)})" }
            if (id != sessionId) return@launch
            val prompt = OrderTools.systemPrompt(menuLines)
            val newClient = GeminiLiveClient(settings.geminiApiKey, prompt, OrderTools.declarations(), liveListener(id))
            val newPlayer = AudioPlayer().also { it.start(viewModelScope) }
            client = newClient
            player = newPlayer
            newClient.connect()
        }
    }

    private fun liveListener(id: Int) = object : GeminiLiveClient.Listener {
        // Les callbacks arrivent sur un thread réseau : on les rejoue dans l'ordre sur le thread principal.
        private fun post(block: suspend () -> Unit) {
            viewModelScope.launch { if (id == sessionId) block() }
        }

        override fun onReady() = post {
            val live = client ?: return@post
            val mic = AudioCapture(getApplication())
            val gate = VoiceGate()
            var lastLevel = 0f
            val failure = mic.start(
                scope = viewModelScope,
                // Le niveau est calculé juste avant l'envoi du morceau, sur le même thread.
                onLevel = { level ->
                    lastLevel = level
                    _ui.update { it.copy(level = level) }
                },
                onChunk = { buffer, length ->
                    val out = gate.process(buffer, length, lastLevel)
                    out.chunks.forEach { live.sendAudio(it, it.size) }
                    if (out.streamEnded) live.sendAudioStreamEnd()
                },
            )
            if (failure != null) {
                endSession(failure)
                return@post
            }
            capture = mic
            retryAttempts = 0
            _ui.update { it.copy(voiceState = VoiceState.LISTENING, micLabel = mic.micLabel, error = null) }
            lastSpokenError = null
            announceReady()
        }

        override fun onInputTranscript(text: String) = post {
            inputBuffer.append(text)
            _ui.update { it.copy(partialText = inputBuffer.toString().trim()) }
        }

        override fun onOutputTranscript(text: String) = post {
            flushInput()
            outputBuffer.append(text)
        }

        override fun onAudio(pcm: ByteArray) {
            if (id == sessionId) player?.enqueue(pcm)
        }

        override fun onToolCalls(calls: List<ToolCall>) = post {
            flushInput()
            val results = calls.map { call ->
                val result = executor.run(call)
                // Une action sur la commande ramène l'écran sur la commande.
                if (call.name in OrderTools.ORDER_TOOLS || call.name == OrderTools.UPDATE_STATUS ||
                    call.name == OrderTools.LIST_ORDERS
                ) showScreen(ScreenView.ORDER)
                ToolResult(call.id, call.name, result)
            }
            if (id == sessionId) client?.sendToolResponse(results)
        }

        override fun onInterrupted() {
            // L'employé parle par-dessus le modèle : on coupe tout de suite ce qui n'est pas encore joué.
            player?.flush()
            post { flushOutput() }
        }

        override fun onTurnComplete() = post {
            flushInput()
            flushOutput()
        }

        override fun onClosed(error: String?) = post { endSession(error) }
    }

    private fun endSession(error: String?, restart: Boolean = true) {
        sessionId++
        capture?.stop()
        capture = null
        client?.close()
        client = null
        player?.stop()
        player = null
        flushInput()
        flushOutput()
        _ui.update { it.copy(voiceState = VoiceState.IDLE, level = 0f, partialText = "", micLabel = "") }
        if (error != null) reportError(error)
        // Écoute permanente : une session coupée (réseau, limite de durée de Gemini) est rouverte toute seule.
        if (restart && foreground && micGranted) scheduleRestart(afterError = error != null)
    }

    private fun flushInput() {
        val text = inputBuffer.toString().trim()
        inputBuffer.clear()
        _ui.update { it.copy(partialText = "", lastHeard = text.ifEmpty { it.lastHeard }) }
    }

    private fun flushOutput() {
        val text = outputBuffer.toString().trim()
        outputBuffer.clear()
        if (text.isNotEmpty()) _ui.update { it.copy(lastReply = text) }
    }

    // ---- Écran et annonces -------------------------------------------------------------------

    /** L'écran change à la voix, puis revient seul sur la commande. */
    private fun showScreen(view: ScreenView) {
        viewJob?.cancel()
        _ui.update { it.copy(view = view) }
        if (view != ScreenView.ORDER) {
            viewJob = viewModelScope.launch {
                delay(VIEW_TIMEOUT_MS)
                _ui.update { it.copy(view = ScreenView.ORDER) }
            }
        }
    }

    private fun announceReady() {
        if (announcedReady) return
        announcedReady = true
        tts.speak("Cars Pizza est prête. Je vous écoute.")
    }

    /** Affiche l'erreur et la lit à voix haute une fois : l'employé ne regarde pas l'écran. */
    private fun reportError(message: String) {
        if (message.contains("Clé API")) geminiBroken = true
        _ui.update { it.copy(error = message) }
        if (message != lastSpokenError) {
            lastSpokenError = message
            tts.speak(message)
        }
    }

    override fun onCleared() {
        retryJob?.cancel()
        androidLoop = false
        endSession(null, restart = false)
        speech.destroy()
        tts.shutdown()
    }

    private companion object {
        const val VIEW_TIMEOUT_MS = 25_000L
    }
}
