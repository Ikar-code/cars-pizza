package fr.btssio.carspizza.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalPizza
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.btssio.carspizza.data.DraftOrder
import fr.btssio.carspizza.data.Pizza
import fr.btssio.carspizza.data.TicketWithDetails
import fr.btssio.carspizza.voice.ScreenView
import kotlinx.coroutines.delay

/**
 * Écran d'affichage seul : aucun bouton, aucun champ, aucun onglet. Tout se commande à la voix ;
 * l'écran montre ce que l'appli a compris, lisible de loin en cuisine.
 */
@Composable
fun HandsFreeScreen(vm: HandsFreeViewModel) {
    val ui by vm.uiState.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val active by vm.activeTickets.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val menu by vm.menu.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().systemBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(ui)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (ui.view) {
                    ScreenView.ORDER -> OrderView(draft, active, now)
                    ScreenView.MENU -> MenuView(menu)
                    ScreenView.HISTORY -> HistoryView(history)
                }
            }
            Footer(ui)
        }
    }
}

@Composable
private fun Header(ui: HandsFreeState) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).background(scheme.primary, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Filled.LocalPizza,
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(23.dp),
                )
            }
            Text(
                text = "Cars Pizza",
                modifier = Modifier.padding(start = 12.dp).weight(1f),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            )
            VoicePill(ui)
        }
        LinearProgressIndicator(
            progress = { if (ui.voiceState == VoiceState.LISTENING) ui.level else 0f },
            modifier = Modifier.fillMaxWidth(),
            color = scheme.secondary,
            trackColor = scheme.surfaceVariant,
        )
    }
}

@Composable
private fun VoicePill(ui: HandsFreeState) {
    val scheme = MaterialTheme.colorScheme
    val (label, container, content) = when {
        ui.needsMicPermission -> Triple("Micro non autorisé", scheme.errorContainer, scheme.onErrorContainer)
        ui.voiceState == VoiceState.LISTENING -> Triple("J'écoute", scheme.secondaryContainer, scheme.onSecondaryContainer)
        ui.voiceState == VoiceState.CONNECTING -> Triple("Connexion…", scheme.tertiaryContainer, scheme.onTertiaryContainer)
        ui.voiceState == VoiceState.PROCESSING -> Triple("Je réfléchis", scheme.primaryContainer, scheme.onPrimaryContainer)
        else -> Triple("Micro en veille", scheme.surfaceVariant, scheme.onSurfaceVariant)
    }
    Surface(shape = RoundedCornerShape(50), color = container, contentColor = content) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

// ---- Commande et tickets -----------------------------------------------------------------------

@Composable
private fun OrderView(draft: DraftOrder, active: List<TicketWithDetails>, now: Long) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CarsCard(modifier = Modifier.fillMaxWidth().weight(0.45f).clipToBounds()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Overline("Commande en cours")
                if (draft.isEmpty) {
                    Text(
                        text = "Dites votre commande",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    draft.lines.take(MAX_DRAFT_LINES).forEach { line ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${line.quantity}×",
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                            Text(
                                text = line.name,
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = Format.price(line.unitPriceCents * line.quantity),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                    if (draft.lines.size > MAX_DRAFT_LINES) {
                        Text("+ ${draft.lines.size - MAX_DRAFT_LINES} autres lignes", style = MaterialTheme.typography.titleMedium)
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Total",
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = Format.price(draft.totalCents),
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        CarsCard(modifier = Modifier.fillMaxWidth().weight(0.55f).clipToBounds()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("À préparer · ${active.size}")
                if (active.isEmpty()) {
                    Text(
                        text = "Aucune commande en attente",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    active.take(MAX_TICKETS).forEach { TicketRow(it, now) }
                    if (active.size > MAX_TICKETS) {
                        Text("+ ${active.size - MAX_TICKETS} autres", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun TicketRow(details: TicketWithDetails, now: Long, showAge: Boolean = true) {
    val (container, content) = statusColors(details.ticket.status)
    val minutes = ((now - details.ticket.createdAtMillis) / 60_000).coerceAtLeast(0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(52.dp).background(container, CircleShape),
        ) {
            Text(
                text = "${details.ticket.shortNumber}",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                color = content,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = details.items.joinToString(", ") { "${it.quantity} ${it.pizzaName}" },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (showAge) {
                    "Depuis $minutes min · ${Format.price(details.ticket.totalCents)}"
                } else {
                    "${Format.dateTime(details.ticket.createdAtMillis)} · ${Format.price(details.ticket.totalCents)}"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusBadge(details.ticket.status)
    }
}

// ---- Menu et historique (affichés sur demande vocale) ------------------------------------------

@Composable
private fun MenuView(menu: List<Pizza>) {
    CarsCard(modifier = Modifier.fillMaxSize().clipToBounds()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Menu · dites « retour » pour revenir")
            if (menu.isEmpty()) {
                Text("Le menu est vide.", style = MaterialTheme.typography.titleLarge)
            }
            menu.take(MAX_MENU).forEach { pizza ->
                val color = if (pizza.isAvailable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = pizza.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = color,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!pizza.isAvailable) {
                        Text(
                            "ÉPUISÉE",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                    Text(Format.price(pizza.priceCents), style = MaterialTheme.typography.titleLarge, color = color)
                }
            }
            if (menu.size > MAX_MENU) Text("+ ${menu.size - MAX_MENU} autres", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun HistoryView(history: List<TicketWithDetails>) {
    CarsCard(modifier = Modifier.fillMaxSize().clipToBounds()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Historique · dites « retour » pour revenir")
            if (history.isEmpty()) {
                Text("Aucune commande terminée ou annulée.", style = MaterialTheme.typography.titleLarge)
            }
            history.take(MAX_TICKETS + 2).forEach { details ->
                TicketRow(details, now = 0L, showAge = false)
            }
        }
    }
}

// ---- Bas de l'écran : ce qui a été compris -----------------------------------------------------

@Composable
private fun Footer(ui: HandsFreeState) {
    val scheme = MaterialTheme.colorScheme
    val heard = ui.partialText.ifBlank { ui.lastHeard }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ui.error?.let {
            Text(it, style = MaterialTheme.typography.titleMedium, color = scheme.error)
        }
        if (heard.isNotBlank()) {
            Text("Entendu : $heard", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (ui.lastReply.isNotBlank()) {
            Text(
                "Réponse : ${ui.lastReply}",
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (heard.isBlank() && ui.lastReply.isBlank() && ui.error == null) {
            Text(
                "Dites par exemple : « deux margherita et une reine, c'est tout ».",
                style = MaterialTheme.typography.bodyLarge,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

private const val MAX_DRAFT_LINES = 6
private const val MAX_TICKETS = 4
private const val MAX_MENU = 12
