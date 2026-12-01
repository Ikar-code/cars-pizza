package fr.btssio.carspizza.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlIntentsTest {
    private fun parse(text: String) = ControlIntents.parse(text)

    @Test fun ticketReadyWithNumber() = assertEquals(ControlIntent.Complete(3), parse("La commande 3 est prête"))

    @Test fun ticketFinishedWithWordNumber() = assertEquals(ControlIntent.Complete(2), parse("le ticket deux est terminé"))

    @Test fun readyWithoutNumberTakesOldest() = assertEquals(ControlIntent.Complete(null), parse("c'est prêt"))

    @Test fun startTicket() = assertEquals(ControlIntent.Start(3), parse("je lance le ticket 3"))

    @Test fun startNext() = assertEquals(ControlIntent.Start(null), parse("on passe à la suivante"))

    @Test fun cancelTicketNeedsNumber() {
        assertEquals(ControlIntent.CancelTicket(4), parse("annule le ticket 4"))
        assertNull(parse("annule la commande"))
    }

    @Test fun finishWithoutNumberIsNotAControlOrder() = assertNull(parse("termine la commande"))

    @Test fun listOrders() = assertEquals(ControlIntent.ListOrders, parse("quelles sont les commandes en cours"))

    @Test fun soldOut() {
        assertEquals(ControlIntent.SoldOut("reine"), parse("plus de reine"))
        assertEquals(ControlIntent.SoldOut("margherita"), parse("il n'y a plus de margherita"))
    }

    @Test fun backInStock() = assertEquals(ControlIntent.BackInStock("la reine"), parse("la reine est de retour"))

    @Test fun screens() {
        assertEquals(ControlIntent.Show(ScreenView.MENU), parse("montre le menu"))
        assertEquals(ControlIntent.Show(ScreenView.HISTORY), parse("affiche l'historique"))
        assertEquals(ControlIntent.Show(ScreenView.ORDER), parse("retour à la commande"))
        assertEquals(ControlIntent.ReadMenu, parse("lis le menu"))
    }

    @Test fun summary() = assertEquals(ControlIntent.DaySummary, parse("bilan du jour"))

    @Test fun yesNo() {
        assertEquals(ControlIntent.Yes, parse("Oui"))
        assertEquals(ControlIntent.No, parse("non"))
    }

    @Test fun pizzaDictationIsNotAControlOrder() {
        assertNull(parse("deux margherita et une reine"))
        assertNull(parse("une pizza"))
    }
}
