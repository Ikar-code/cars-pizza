package fr.btssio.carspizza.voice

import fr.btssio.carspizza.data.ConfirmResult
import fr.btssio.carspizza.data.OrderRepository
import fr.btssio.carspizza.data.PizzaInput
import fr.btssio.carspizza.data.TicketStatus
import fr.btssio.carspizza.data.TicketWithDetails
import fr.btssio.carspizza.ui.Format
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exécute les outils (appelés par Gemini, ou par l'analyse locale en mode de repli) et renvoie
 * un résultat JSON. C'est ici, et nulle part ailleurs, que les données changent.
 * Les actions irréversibles exigent `confirmed = true` : sans lui, rien n'est modifié.
 */
class ToolExecutor(
    private val repo: OrderRepository,
    private val showScreen: (ScreenView) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend fun run(call: ToolCall): JSONObject = try {
        when (call.name) {
            OrderTools.ADD -> toolAdd(call.args)
            OrderTools.REMOVE -> toolRemove(call.args)
            OrderTools.READ -> orderJson()
            OrderTools.VALIDATE -> toolValidate()
            OrderTools.CANCEL -> toolCancelDraft()
            OrderTools.LIST_ORDERS -> toolListOrders(call.args)
            OrderTools.UPDATE_STATUS -> toolUpdateStatus(call.args)
            OrderTools.DAY_SUMMARY -> toolDaySummary()
            OrderTools.READ_MENU -> toolReadMenu()
            OrderTools.SET_AVAILABILITY -> toolSetAvailability(call.args)
            OrderTools.SET_PRICE -> toolSetPrice(call.args)
            OrderTools.ADD_MENU -> toolAddMenu(call.args)
            OrderTools.DELETE_MENU -> toolDeleteMenu(call.args)
            OrderTools.SHOW_SCREEN -> toolShowScreen(call.args)
            else -> JSONObject().put("error", "Outil inconnu : ${call.name}")
        }
    } catch (e: Exception) {
        JSONObject().put("error", "L'opération a échoué : ${e.message}")
    }

    // ---- Commande en cours -------------------------------------------------------------------

    private suspend fun orderParser(): CommandParser =
        CommandParser(repo.availablePizzas().map { MenuEntry(it.id, it.name) })

    /** Pour gérer le menu, on retrouve aussi les pizzas épuisées. */
    private suspend fun menuParser(): CommandParser =
        CommandParser(repo.allPizzas().map { MenuEntry(it.id, it.name) })

    private suspend fun toolAdd(args: JSONObject): JSONObject {
        val parser = orderParser()
        val results = JSONArray()
        val items = args.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val requested = item.optString("pizza")
            val quantity = item.optInt("quantity", 1).coerceAtLeast(1)
            results.put(
                when (val match = parser.resolve(requested)) {
                    is MenuMatch.Found ->
                        if (repo.addToDraft(match.entry.id, quantity)) {
                            JSONObject().put("pizza", match.entry.name).put("status", "added").put("quantity", quantity)
                        } else {
                            JSONObject().put("pizza", match.entry.name).put("status", "unavailable")
                        }
                    is MenuMatch.Ambiguous ->
                        JSONObject().put("requested", requested).put("status", "ambiguous")
                            .put("options", JSONArray(match.names))
                    MenuMatch.NotFound ->
                        JSONObject().put("requested", requested).put("status", "not_on_menu")
                }
            )
        }
        return orderJson().put("results", results)
    }

    private suspend fun toolRemove(args: JSONObject): JSONObject {
        val parser = orderParser()
        val results = JSONArray()
        val items = args.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val requested = item.optString("pizza")
            val quantity = if (item.has("quantity")) item.optInt("quantity").coerceAtLeast(1) else null
            results.put(
                when (val match = parser.resolve(requested)) {
                    is MenuMatch.Found -> {
                        val removed = repo.removeFromDraft(match.entry.id, quantity)
                        JSONObject().put("pizza", match.entry.name)
                            .put("status", if (removed > 0) "removed" else "not_in_order")
                            .put("quantity", removed)
                    }
                    is MenuMatch.Ambiguous ->
                        JSONObject().put("requested", requested).put("status", "ambiguous")
                            .put("options", JSONArray(match.names))
                    MenuMatch.NotFound ->
                        JSONObject().put("requested", requested).put("status", "not_on_menu")
                }
            )
        }
        return orderJson().put("results", results)
    }

    private suspend fun toolValidate(): JSONObject = when (val result = repo.confirmDraft()) {
        ConfirmResult.Empty -> JSONObject().put("status", "empty_order")
        is ConfirmResult.Confirmed -> JSONObject()
            .put("status", "validated")
            .put("ticket_number", result.shortNumber)
            .put("total", Format.price(result.totalCents))
        is ConfirmResult.Failed -> JSONObject().put("status", "failed").put("error", result.reason)
    }

    private suspend fun toolCancelDraft(): JSONObject =
        JSONObject().put("status", if (repo.cancelDraft()) "cancelled" else "nothing_to_cancel")

    private fun orderJson(): JSONObject {
        val current = repo.currentDraft()
        val lines = JSONArray()
        current.lines.forEach {
            lines.put(
                JSONObject().put("pizza", it.name).put("quantity", it.quantity)
                    .put("unit_price", Format.price(it.unitPriceCents))
            )
        }
        return JSONObject().put("order", lines).put("total", Format.price(current.totalCents))
    }

    // ---- Tickets enregistrés -----------------------------------------------------------------

    private suspend fun activeTickets(): List<TicketWithDetails> =
        repo.recentTickets()
            .filter { it.ticket.status == TicketStatus.PENDING || it.ticket.status == TicketStatus.PREPARING }
            .sortedBy { it.ticket.createdAtMillis }

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        timeInMillis = clock()
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private suspend fun todayTickets(): List<TicketWithDetails> =
        repo.recentTickets().filter { it.ticket.createdAtMillis >= startOfToday() }.sortedBy { it.ticket.createdAtMillis }

    private fun statusFr(status: TicketStatus): String = when (status) {
        TicketStatus.PENDING -> "en attente"
        TicketStatus.PREPARING -> "en préparation"
        TicketStatus.COMPLETED -> "terminée"
        TicketStatus.CANCELLED -> "annulée"
    }

    private fun ticketJson(details: TicketWithDetails): JSONObject = JSONObject()
        .put("ticket_number", details.ticket.shortNumber)
        .put("status", statusFr(details.ticket.status))
        .put("items", JSONArray(details.items.map { "${it.quantity} ${it.pizzaName}" }))
        .put("total", Format.price(details.ticket.totalCents))
        .put("waiting_minutes", ((clock() - details.ticket.createdAtMillis) / 60_000).coerceAtLeast(0))

    private suspend fun toolListOrders(args: JSONObject): JSONObject {
        val today = args.optString("scope") == "today"
        val tickets = (if (today) todayTickets() else activeTickets()).take(MAX_LISTED)
        return JSONObject()
            .put("count", tickets.size)
            .put("tickets", JSONArray().also { array -> tickets.forEach { array.put(ticketJson(it)) } })
    }

    private suspend fun toolUpdateStatus(args: JSONObject): JSONObject {
        val action = args.optString("action")
        val number = if (args.has("ticket_number")) args.optInt("ticket_number") else null
        val confirmed = args.optBoolean("confirmed", false)
        if (action !in listOf("start", "complete", "cancel")) {
            return JSONObject().put("error", "Action inconnue : $action")
        }
        if (action == "cancel" && number == null) {
            return JSONObject().put("status", "ticket_number_required")
        }

        val active = activeTickets()
        val target = when {
            number != null -> active.lastOrNull { it.ticket.shortNumber == number }
            action == "start" -> active.firstOrNull { it.ticket.status == TicketStatus.PENDING }
            else -> active.firstOrNull { it.ticket.status == TicketStatus.PREPARING } ?: active.firstOrNull()
        } ?: return JSONObject().put("status", if (number != null) "ticket_not_found" else "no_active_ticket")
            .apply { if (number != null) put("ticket_number", number) }

        val shortNumber = target.ticket.shortNumber
        val id = target.ticket.id
        val current = target.ticket.status

        when (action) {
            "start" -> {
                if (current != TicketStatus.PENDING) return unchanged(shortNumber, current)
                repo.advance(id)
            }
            "complete" -> {
                if (current == TicketStatus.PENDING) repo.advance(id)
                repo.advance(id)
            }
            "cancel" -> {
                if (!confirmed) {
                    return JSONObject().put("status", "confirmation_required")
                        .put("ticket_number", shortNumber).put("items", ticketJson(target).get("items"))
                }
                repo.cancelTicket(id)
            }
        }
        val after = repo.recentTickets().firstOrNull { it.ticket.id == id }?.ticket?.status ?: current
        return JSONObject().put("status", "updated").put("ticket_number", shortNumber).put("ticket_status", statusFr(after))
    }

    private fun unchanged(number: Int, status: TicketStatus) =
        JSONObject().put("status", "unchanged").put("ticket_number", number).put("ticket_status", statusFr(status))

    private suspend fun toolDaySummary(): JSONObject {
        val today = todayTickets()
        fun count(status: TicketStatus) = today.count { it.ticket.status == status }
        val revenue = today.filter { it.ticket.status != TicketStatus.CANCELLED }.sumOf { it.ticket.totalCents }
        return JSONObject()
            .put("tickets_today", today.size)
            .put("waiting", count(TicketStatus.PENDING))
            .put("preparing", count(TicketStatus.PREPARING))
            .put("completed", count(TicketStatus.COMPLETED))
            .put("cancelled", count(TicketStatus.CANCELLED))
            .put("revenue_excluding_cancelled", Format.price(revenue))
    }

    // ---- Menu --------------------------------------------------------------------------------

    private suspend fun toolReadMenu(): JSONObject {
        val pizzas = JSONArray()
        repo.allPizzas().forEach {
            pizzas.put(
                JSONObject().put("pizza", it.name).put("price", Format.price(it.priceCents)).put("available", it.isAvailable)
            )
        }
        return JSONObject().put("menu", pizzas)
    }

    /** Résout un nom dit à voix haute ; renvoie la pizza, ou le résultat JSON à répondre au modèle. */
    private suspend fun findPizza(requested: String): Pair<MenuEntry?, JSONObject?> =
        when (val match = menuParser().resolve(requested)) {
            is MenuMatch.Found -> match.entry to null
            is MenuMatch.Ambiguous ->
                null to JSONObject().put("status", "ambiguous").put("options", JSONArray(match.names))
            MenuMatch.NotFound -> null to JSONObject().put("status", "not_on_menu").put("requested", requested)
        }

    private suspend fun toolSetAvailability(args: JSONObject): JSONObject {
        val (entry, failure) = findPizza(args.optString("pizza"))
        if (entry == null) return failure!!
        val available = args.optBoolean("available", true)
        repo.setAvailable(entry.id, available)
        return JSONObject().put("status", "updated").put("pizza", entry.name).put("available", available)
    }

    private fun parsePriceCents(args: JSONObject, key: String): Int? {
        val euros = args.optDouble(key, Double.NaN)
        if (euros.isNaN()) return null
        val cents = Math.round(euros * 100).toInt()
        return cents.takeIf { it in MIN_PRICE_CENTS..MAX_PRICE_CENTS }
    }

    private suspend fun toolSetPrice(args: JSONObject): JSONObject {
        val cents = parsePriceCents(args, "price_euros") ?: return JSONObject().put("status", "invalid_price")
        val (entry, failure) = findPizza(args.optString("pizza"))
        if (entry == null) return failure!!
        val pizza = repo.allPizzas().firstOrNull { it.id == entry.id } ?: return JSONObject().put("status", "not_on_menu")
        val ok = repo.updatePizza(
            pizza.id,
            PizzaInput(pizza.name, pizza.description, cents, pizza.preparationMinutes),
        )
        return if (ok) {
            JSONObject().put("status", "updated").put("pizza", pizza.name).put("price", Format.price(cents))
        } else {
            JSONObject().put("status", "failed")
        }
    }

    private suspend fun toolAddMenu(args: JSONObject): JSONObject {
        val name = args.optString("name").trim()
        if (name.isEmpty()) return JSONObject().put("status", "missing_name")
        val cents = parsePriceCents(args, "price_euros") ?: return JSONObject().put("status", "invalid_price")
        val minutes = args.optInt("preparation_minutes", DEFAULT_PREPARATION_MINUTES).coerceIn(1, 120)
        return if (repo.createPizza(PizzaInput(name, null, cents, minutes))) {
            JSONObject().put("status", "added").put("pizza", name).put("price", Format.price(cents))
        } else {
            JSONObject().put("status", "name_taken").put("pizza", name)
        }
    }

    private suspend fun toolDeleteMenu(args: JSONObject): JSONObject {
        val (entry, failure) = findPizza(args.optString("pizza"))
        if (entry == null) return failure!!
        if (!args.optBoolean("confirmed", false)) {
            return JSONObject().put("status", "confirmation_required").put("pizza", entry.name)
        }
        repo.deletePizza(entry.id)
        return JSONObject().put("status", "deleted").put("pizza", entry.name)
    }

    // ---- Écran -------------------------------------------------------------------------------

    private fun toolShowScreen(args: JSONObject): JSONObject {
        val view = when (args.optString("view")) {
            "menu" -> ScreenView.MENU
            "history" -> ScreenView.HISTORY
            "order" -> ScreenView.ORDER
            else -> return JSONObject().put("error", "Écran inconnu")
        }
        showScreen(view)
        return JSONObject().put("status", "shown").put("view", args.optString("view"))
    }

    private companion object {
        const val MAX_LISTED = 12
        const val DEFAULT_PREPARATION_MINUTES = 10
        const val MIN_PRICE_CENTS = 50
        const val MAX_PRICE_CENTS = 20_000
    }
}
