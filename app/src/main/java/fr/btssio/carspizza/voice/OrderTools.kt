package fr.btssio.carspizza.voice

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ce que Gemini a le droit de faire. L'appli est entièrement pilotée à la voix : chaque action
 * de l'ancienne interface tactile (ticket, états, menu, écrans) est un outil.
 * Le modèle comprend la phrase, mais c'est l'application qui modifie les données et renvoie le
 * résultat : il ne peut ni inventer un prix ni valider sans appeler l'outil correspondant.
 */
object OrderTools {
    // Commande en cours
    const val ADD = "add_pizzas"
    const val REMOVE = "remove_pizzas"
    const val READ = "read_order"
    const val VALIDATE = "validate_order"
    const val CANCEL = "cancel_order"

    // Tickets enregistrés
    const val LIST_ORDERS = "list_orders"
    const val UPDATE_STATUS = "update_order_status"
    const val DAY_SUMMARY = "day_summary"

    // Menu
    const val READ_MENU = "read_menu"
    const val SET_AVAILABILITY = "set_pizza_availability"
    const val SET_PRICE = "set_pizza_price"
    const val ADD_MENU = "add_menu_pizza"
    const val DELETE_MENU = "delete_menu_pizza"

    // Écran
    const val SHOW_SCREEN = "show_screen"

    /** Ces outils concernent la commande en cours : l'écran revient sur la commande. */
    val ORDER_TOOLS = setOf(ADD, REMOVE, READ, VALIDATE, CANCEL)

    /** Consignes du modèle. [menuLines] : une ligne par pizza disponible, ex. « - Reine (11,00 €) ». */
    fun systemPrompt(menuLines: List<String>): String = buildString {
        appendLine("Tu es l'assistant vocal MAINS LIBRES d'une pizzeria. Un seul employé prépare les pizzas ET prend les commandes. Il ne touche jamais l'écran : tout se fait à la voix, et il ne regarde pas l'écran. Tu écoutes en permanence, dans une cuisine bruyante.")
        appendLine()
        appendLine("Règles générales :")
        appendLine("- Parle uniquement en français, en phrases très courtes (3 à 10 mots). Après chaque ordre exécuté, confirme-le à voix haute, car l'employé ne lit pas l'écran.")
        appendLine("- Tu ne modifies jamais rien toi-même : tu appelles toujours un outil et tu répètes uniquement ce qu'il renvoie. N'invente jamais une pizza, un prix, un total ou un numéro de ticket.")
        appendLine("- Ignore tout ce qui n'est pas un ordre pour toi (bruit, discussion avec un client, conversation) : ne réponds pas et n'appelle aucun outil.")
        appendLine("- Si un nom de pizza est ambigu ou inconnu, demande de préciser au lieu de deviner.")
        appendLine("- Dis « ticket 3 » pour le numéro court d'un ticket.")
        appendLine()
        appendLine("Commande en cours :")
        appendLine("- Quand l'employé cite des pizzas, appelle add_pizzas UNE seule fois pour toute la phrase. « enlève », « retire » : remove_pizzas. « récap », « c'est combien » : read_order. « valide », « c'est tout » : validate_order. « annule la commande » (sans numéro) : cancel_order.")
        appendLine()
        appendLine("Tickets enregistrés :")
        appendLine("- « quelles commandes en cours », « qu'est-ce qu'il y a à faire » : list_orders. Lis les tickets du plus ancien au plus récent, sans phrase inutile.")
        appendLine("- « je lance le ticket 3 », « on commence la suivante » : update_order_status avec action start. « le ticket 3 est prêt », « la commande est sortie » : action complete. Sans numéro, l'outil prend le plus ancien ticket concerné.")
        appendLine("- « annule le ticket 3 » : update_order_status avec action cancel.")
        appendLine("- « bilan du jour », « combien on a fait » : day_summary.")
        appendLine()
        appendLine("Menu :")
        appendLine("- « lis le menu » : read_menu. « plus de reine » : set_pizza_availability avec available false ; « la reine est de retour » : available true.")
        appendLine("- « mets la margherita à 10 euros 50 » : set_pizza_price. « ajoute au menu une calzone à 12 euros » : add_menu_pizza. « supprime la calzone du menu » : delete_menu_pizza.")
        appendLine("- Le menu ci-dessous peut être périmé : en cas de doute, appelle read_menu.")
        appendLine()
        appendLine("Actions irréversibles (annuler un ticket enregistré, supprimer une pizza du menu) :")
        appendLine("- Appelle d'abord l'outil SANS confirmed. S'il répond confirmation_required, demande à voix haute « Je confirme ? » et attends la réponse.")
        appendLine("- Si l'employé répond oui, rappelle l'outil avec confirmed true. S'il répond non ou ne répond pas, n'appelle plus rien. Ne mets JAMAIS confirmed true de ta propre initiative.")
        appendLine()
        appendLine("Écran (que l'employé voit de loin) :")
        appendLine("- « montre le menu », « montre l'historique », « retour à la commande » : show_screen.")
        appendLine()
        appendLine("Menu disponible :")
        menuLines.forEach { appendLine(it) }
    }

    fun declarations(): JSONArray = JSONArray().put(
        JSONObject().put(
            "functionDeclarations",
            JSONArray()
                .put(
                    function(
                        ADD,
                        "Ajoute des pizzas à la commande en cours. À appeler dès que l'employé dicte des pizzas.",
                        itemsParameter("Nombre de pizzas ; 1 si l'employé n'en précise pas."),
                    )
                )
                .put(
                    function(
                        REMOVE,
                        "Retire des pizzas de la commande en cours. Sans quantité, retire toute la ligne.",
                        itemsParameter("Nombre de pizzas à retirer ; à omettre pour tout retirer."),
                    )
                )
                .put(function(READ, "Lit le contenu et le total de la commande en cours."))
                .put(function(VALIDATE, "Valide et enregistre la commande en cours (« c'est tout », « valide »)."))
                .put(function(CANCEL, "Abandonne la commande en cours, pas encore enregistrée."))
                .put(
                    function(
                        LIST_ORDERS,
                        "Liste les tickets enregistrés, du plus ancien au plus récent, avec leur état.",
                        params(
                            "scope" to enumProp("active = en attente et en préparation (par défaut) ; today = tout ce qui a été pris aujourd'hui.", "active", "today"),
                        ),
                    )
                )
                .put(
                    function(
                        UPDATE_STATUS,
                        "Change l'état d'un ticket enregistré : start (en attente vers en préparation), complete (terminé), cancel (annulé, demande confirmation).",
                        params(
                            "action" to enumProp("Ce qu'il faut faire du ticket.", "start", "complete", "cancel"),
                            "ticket_number" to prop("INTEGER", "Numéro court du ticket (ticket 3). À omettre pour le plus ancien ticket concerné ; obligatoire pour cancel."),
                            "confirmed" to prop("BOOLEAN", "true seulement si l'employé vient de répondre oui à ta demande de confirmation."),
                            required = listOf("action"),
                        ),
                    )
                )
                .put(function(DAY_SUMMARY, "Bilan du jour : nombre de tickets par état et chiffre d'affaires."))
                .put(function(READ_MENU, "Lit toute la carte avec les prix et les pizzas épuisées."))
                .put(
                    function(
                        SET_AVAILABILITY,
                        "Marque une pizza comme épuisée (available false) ou de nouveau disponible (available true).",
                        params(
                            "pizza" to prop("STRING", "Nom de la pizza."),
                            "available" to prop("BOOLEAN", "false si elle est épuisée, true si elle est de retour."),
                            required = listOf("pizza", "available"),
                        ),
                    )
                )
                .put(
                    function(
                        SET_PRICE,
                        "Change le prix d'une pizza du menu.",
                        params(
                            "pizza" to prop("STRING", "Nom de la pizza."),
                            "price_euros" to prop("NUMBER", "Nouveau prix en euros, ex. 10.5."),
                            required = listOf("pizza", "price_euros"),
                        ),
                    )
                )
                .put(
                    function(
                        ADD_MENU,
                        "Ajoute une nouvelle pizza au menu.",
                        params(
                            "name" to prop("STRING", "Nom de la nouvelle pizza."),
                            "price_euros" to prop("NUMBER", "Prix en euros."),
                            "preparation_minutes" to prop("INTEGER", "Temps de préparation ; 10 par défaut."),
                            required = listOf("name", "price_euros"),
                        ),
                    )
                )
                .put(
                    function(
                        DELETE_MENU,
                        "Supprime une pizza du menu (demande confirmation). Les anciens tickets restent lisibles.",
                        params(
                            "pizza" to prop("STRING", "Nom de la pizza."),
                            "confirmed" to prop("BOOLEAN", "true seulement si l'employé vient de répondre oui à ta demande de confirmation."),
                            required = listOf("pizza"),
                        ),
                    )
                )
                .put(
                    function(
                        SHOW_SCREEN,
                        "Change ce que l'écran affiche : la commande et les tickets, le menu, ou l'historique du jour.",
                        params(
                            "view" to enumProp("Écran à afficher.", "order", "menu", "history"),
                            required = listOf("view"),
                        ),
                    )
                )
        )
    )

    // BLOCKING : le modèle attend le résultat de l'outil avant de parler, donc sa réponse
    // reflète ce qui a réellement été fait (pizza indisponible, total, numéro de ticket...).
    private fun function(name: String, description: String, parameters: JSONObject? = null): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put("behavior", "BLOCKING")
            .apply { if (parameters != null) put("parameters", parameters) }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun enumProp(description: String, vararg values: String): JSONObject =
        prop("STRING", description).put("enum", JSONArray(values.toList()))

    private fun params(vararg properties: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val props = JSONObject()
        properties.forEach { props.put(it.first, it.second) }
        return JSONObject().put("type", "OBJECT").put("properties", props)
            .apply { if (required.isNotEmpty()) put("required", JSONArray(required)) }
    }

    private fun itemsParameter(quantityDescription: String): JSONObject {
        val item = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("pizza", prop("STRING", "Nom de la pizza, tel qu'au menu."))
                    .put("quantity", prop("INTEGER", quantityDescription)),
            )
            .put("required", JSONArray().put("pizza"))
        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().put("items", JSONObject().put("type", "ARRAY").put("items", item)))
            .put("required", JSONArray().put("items"))
    }
}
