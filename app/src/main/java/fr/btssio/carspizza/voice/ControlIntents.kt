package fr.btssio.carspizza.voice

/**
 * Ordres de gestion (hors dictée de pizzas) reconnus localement. Servent uniquement au mode de repli
 * sans Gemini : avec Gemini, c'est le modèle qui comprend ces phrases et appelle les outils.
 */
sealed interface ControlIntent {
    data object ListOrders : ControlIntent
    data class Show(val view: ScreenView) : ControlIntent
    data class Start(val ticket: Int?) : ControlIntent
    data class Complete(val ticket: Int?) : ControlIntent
    data class CancelTicket(val ticket: Int) : ControlIntent
    data class SoldOut(val pizza: String) : ControlIntent
    data class BackInStock(val pizza: String) : ControlIntent
    data object ReadMenu : ControlIntent
    data object DaySummary : ControlIntent
    data object Yes : ControlIntent
    data object No : ControlIntent
}

object ControlIntents {
    private val NUMBER_WORDS = mapOf(
        "un" to 1, "une" to 1, "premier" to 1, "deux" to 2, "deuxieme" to 2, "trois" to 3, "quatre" to 4,
        "cinq" to 5, "six" to 6, "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11,
        "douze" to 12, "treize" to 13, "quatorze" to 14, "quinze" to 15, "seize" to 16, "vingt" to 20,
    )

    private val YES = Regex("""^(oui|ouais|ok|d accord|je confirme|confirme|vas y|c est bon|affirmatif|exact)$""")
    private val NO = Regex("""^(non|non merci|laisse tomber|stop|pas du tout|surtout pas)$""")

    private val TICKET_REF = Regex("""\b(?:ticket|commande|numero|n)\s+(?:numero\s+)?(\d+|[a-z]+)\b""")
    private val CANCEL_TICKET = Regex("""\b(annule|annuler|supprime|supprimer)\b""")
    private val READY = Regex("""\b(est pret[es]?|sont pret[es]?|pret[es]?|sorti[es]?|servi[es]?|livre[es]?)\b""")
    private val FINISH = Regex("""\b(termine|terminer|finis|fini)\b""")
    private val START = Regex("""\b(lance|lancer|demarre|demarrer|commence|commencer|passe a|attaque|je prends|je m occupe de)\b""")
    private val NEXT = Regex("""\b(suivant|suivante|prochain|prochaine)\b""")
    private val ORDERS_WORD = Regex("""\b(commandes|tickets)\b""")
    private val ORDERS_QUESTION = Regex("""\b(cours|attente|reste|quelles|quels|liste|preparer|faire|toutes)\b""")
    private val SHOW_VERB = Regex("""\b(affiche|afficher|montre|montrer|ouvre|ouvrir|passe sur|va sur)\b""")
    private val READ_MENU = Regex("""\b(lis|lire|dis|donne)\b.*\b(menu|carte)\b|\bquel est le menu\b|\bquelles pizzas\b""")
    private val SUMMARY = Regex("""\b(bilan|chiffre d affaires|recette|combien de commandes|combien on a fait)\b""")
    private val SOLD_OUT = Regex("""^(?:il n y a plus de|on n a plus de|nous n avons plus de|y a plus de|il y a plus de|plus de|rupture de)\s+(.+)$""")
    private val BACK_1 = Regex("""^(.+?)\s+(?:est|sont)\s+(?:de retour|de nouveau disponibles?|redisponibles?|a nouveau disponibles?)$""")
    private val BACK_2 = Regex("""^(?:remets?|remettez)\s+(.+?)\s+(?:au menu|en stock|disponibles?)$""")

    private fun number(token: String): Int? = token.toIntOrNull() ?: NUMBER_WORDS[token]

    private fun ticketRef(text: String): Int? =
        TICKET_REF.findAll(text).mapNotNull { number(it.groupValues[1]) }.firstOrNull()

    /** @return l'ordre reconnu, ou null si la phrase n'est pas un ordre de gestion. */
    fun parse(raw: String): ControlIntent? {
        val t = CommandParser.normalize(raw)
        if (t.isEmpty()) return null
        if (YES.matches(t)) return ControlIntent.Yes
        if (NO.matches(t)) return ControlIntent.No

        val ref = ticketRef(t)
        if (ref != null && CANCEL_TICKET.containsMatchIn(t)) return ControlIntent.CancelTicket(ref)

        val mentionsTicket = Regex("""\b(commande|ticket|pizzas?)\b""").containsMatchIn(t)
        if (READY.containsMatchIn(t) && (ref != null || mentionsTicket || t.startsWith("c est"))) {
            return ControlIntent.Complete(ref)
        }
        if (ref != null && FINISH.containsMatchIn(t)) return ControlIntent.Complete(ref)
        if (START.containsMatchIn(t) && (ref != null || NEXT.containsMatchIn(t))) return ControlIntent.Start(ref)

        if (ORDERS_WORD.containsMatchIn(t) && ORDERS_QUESTION.containsMatchIn(t)) return ControlIntent.ListOrders
        if (SUMMARY.containsMatchIn(t)) return ControlIntent.DaySummary

        if (READ_MENU.containsMatchIn(t)) return ControlIntent.ReadMenu
        if (SHOW_VERB.containsMatchIn(t)) {
            return when {
                "menu" in t || "carte" in t -> ControlIntent.Show(ScreenView.MENU)
                "historique" in t -> ControlIntent.Show(ScreenView.HISTORY)
                "commande" in t || "accueil" in t || "ecran principal" in t -> ControlIntent.Show(ScreenView.ORDER)
                else -> null
            }
        }
        if (t.startsWith("retour")) return ControlIntent.Show(ScreenView.ORDER)

        SOLD_OUT.find(t)?.let { return ControlIntent.SoldOut(it.groupValues[1]) }
        (BACK_1.find(t) ?: BACK_2.find(t))?.let { return ControlIntent.BackInStock(it.groupValues[1]) }
        return null
    }
}

/** Phrases lues à voix haute en mode de repli, à partir des résultats JSON des outils. */
object SpokenReplies {
    fun orders(json: org.json.JSONObject): String {
        val tickets = json.optJSONArray("tickets") ?: return "Aucune commande en cours."
        if (tickets.length() == 0) return "Aucune commande en cours."
        val parts = (0 until tickets.length()).mapNotNull { tickets.optJSONObject(it) }.map { t ->
            val items = t.optJSONArray("items")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            "ticket ${t.optInt("ticket_number")}, ${items.joinToString(" et ")}, ${t.optString("status")}"
        }
        return "${parts.size} commande${if (parts.size > 1) "s" else ""} : ${parts.joinToString(". ")}."
    }

    fun menu(json: org.json.JSONObject): String {
        val menu = json.optJSONArray("menu") ?: return "Le menu est vide."
        if (menu.length() == 0) return "Le menu est vide."
        return (0 until menu.length()).mapNotNull { menu.optJSONObject(it) }.joinToString(". ") {
            val name = it.optString("pizza")
            if (it.optBoolean("available", true)) "$name ${it.optString("price")}" else "$name épuisée"
        } + "."
    }

    fun status(json: org.json.JSONObject): String = when (json.optString("status")) {
        "updated" -> "Ticket ${json.optInt("ticket_number")} ${json.optString("ticket_status")}."
        "unchanged" -> "Le ticket ${json.optInt("ticket_number")} est déjà ${json.optString("ticket_status")}."
        "ticket_not_found" -> "Je ne trouve pas le ticket ${json.optInt("ticket_number")}."
        "no_active_ticket" -> "Aucune commande en cours."
        "ticket_number_required" -> "Dites le numéro du ticket à annuler."
        else -> json.optString("error", "Je n'ai pas pu le faire.")
    }

    fun availability(json: org.json.JSONObject): String = when (json.optString("status")) {
        "updated" ->
            if (json.optBoolean("available")) "${json.optString("pizza")} est de nouveau disponible."
            else "${json.optString("pizza")} est épuisée."
        "ambiguous" -> "Précisez : ${json.optJSONArray("options")?.let { a -> (0 until a.length()).joinToString(" ou ") { a.optString(it) } }} ?"
        "not_on_menu" -> "Cette pizza n'est pas au menu."
        else -> json.optString("error", "Je n'ai pas pu le faire.")
    }

    fun summary(json: org.json.JSONObject): String =
        "${json.optInt("tickets_today")} tickets aujourd'hui : ${json.optInt("completed")} terminés, " +
            "${json.optInt("preparing")} en préparation, ${json.optInt("waiting")} en attente, " +
            "${json.optInt("cancelled")} annulés. Total : ${json.optString("revenue_excluding_cancelled")}."
}
