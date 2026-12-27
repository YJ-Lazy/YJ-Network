package io.nekohasekai.sfa.compose.screen.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardLayoutTest {
    @Test
    fun keepsTheUsersTrafficOrderWhenPairing() {
        val order = listOf(CardGroup.DownloadTraffic, CardGroup.UploadTraffic, CardGroup.Profiles)
        assertEquals(
            listOf(CardRenderItem(order.take(2), true), CardRenderItem(listOf(CardGroup.Profiles), false)),
            processCardsForRendering(order, order.toSet()),
        )
    }

    @Test
    fun hiddenOrSeparatedTrafficTilesDoNotReappear() {
        val order = listOf(CardGroup.UploadTraffic, CardGroup.ClashMode, CardGroup.DownloadTraffic)
        assertEquals(
            order.map { CardRenderItem(listOf(it), false) },
            processCardsForRendering(order, order.toSet()),
        )
        assertEquals(
            listOf(CardRenderItem(listOf(CardGroup.DownloadTraffic), false)),
            processCardsForRendering(order, setOf(CardGroup.DownloadTraffic)),
        )
    }

    @Test
    fun avoidsDuplicateLazyKeysInSavedLayouts() {
        val order = listOf(CardGroup.Profiles, CardGroup.Profiles, CardGroup.Connections, CardGroup.Debug)
        assertEquals(
            listOf(CardRenderItem(listOf(CardGroup.Profiles), false), CardRenderItem(order.takeLast(2), true)),
            processCardsForRendering(order, order.toSet()),
        )
    }
}
