package io.nekohasekai.sfa.compose.screen.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.component.RemoteControlMenuItems
import io.nekohasekai.sfa.compose.component.rememberRemoteServers
import io.nekohasekai.sfa.compose.navigation.NewProfileArgs
import io.nekohasekai.sfa.compose.screen.settings.RootSessionPanel
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.launch

data class CardRenderItem(val cards: List<CardGroup>, val isRow: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    serviceStatus: Status = Status.Stopped,
    rootStandby: Boolean = false,
    onOpenGroups: () -> Unit = {},
    onOpenConnections: () -> Unit = {},
    onOpenNetworkQuality: (String) -> Unit = {},
    onOpenStun: (String) -> Unit = {},
    onOpenNewProfile: (NewProfileArgs) -> Unit = {},
    viewModel: DashboardViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val remoteServer by RemoteControlManager.remoteServer.collectAsState()
    val remoteConnected by RemoteControlManager.isConnected.collectAsState()
    val isRemote = remoteServer != null
    val remoteServers by rememberRemoteServers()
    var showOthersMenu by remember { mutableStateOf(false) }

    OverrideTopBar {
        TopAppBar(
            title = {
                Text(stringResource(R.string.title_dashboard), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            },
            actions = {
                IconButton(
                    onClick = viewModel::toggleCardSettingsDialog,
                    modifier = Modifier.padding(end = 8.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.dashboard_items))
                }
                if (remoteServers.isNotEmpty()) Box {
                    IconButton(onClick = { showOthersMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.title_others))
                    }
                    DropdownMenu(
                        expanded = showOthersMenu,
                        onDismissRequest = { showOthersMenu = false },
                    ) {
                        RemoteControlMenuItems(
                            servers = remoteServers,
                            leadingDivider = false,
                            onAction = { showOthersMenu = false },
                        )
                    }
                }
            },
        )
    }

    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Offer the built-in rewrite only for sing-box configuration validation failures.
    val updateErrorProfileId = uiState.updateErrorProfileId
    if (updateErrorProfileId != null && uiState.updateErrorMessage != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateError,
            title = { Text(stringResource(R.string.error_title)) },
            text = {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    Text(uiState.updateErrorMessage.orEmpty())
                    Text(
                        text = stringResource(R.string.subscription_rewrite_fallback_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.rewriteProfileWithBuiltin(updateErrorProfileId) },
                    enabled = uiState.rewritingProfileId == null,
                ) {
                    if (uiState.rewritingProfileId == updateErrorProfileId) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(stringResource(R.string.subscription_rewrite_action))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissUpdateError,
                    enabled = uiState.rewritingProfileId == null,
                ) {
                    Text(stringResource(R.string.ok))
                }
            },
        )
    }

    // Show dashboard settings bottom sheet
    if (uiState.showCardSettingsDialog) {
        DashboardSettingsBottomSheet(
            sheetState = sheetState,
            visibleCards = uiState.visibleCards,
            cardOrder = uiState.cardOrder,
            onToggleCard = viewModel::toggleCardVisibility,
            onReorderCards = viewModel::reorderCards,
            onResetOrder = viewModel::resetCardOrder,
            onDismiss = {
                scope.launch {
                    sheetState.hide()
                    viewModel.closeCardSettingsDialog()
                }
            },
        )
    }

    if (isRemote && !remoteConnected) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    val scaffoldPadding = LocalScaffoldPadding.current

    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (isRemote) 84.dp else 16.dp),
        ) {
            if (io.nekohasekai.sfa.compose.theme.newYearEdition) {
                item(key = "new-year-2027") { NewYearGreeting() }
            }
            if (!isRemote) {
                item(key = "service-overview") {
                    RootSessionPanel(serviceStatus, dashboard = true) {
                        ServiceOverviewCard(
                            status = serviceStatus,
                            standby = rootStandby && serviceStatus == Status.Started,
                            state = uiState,
                            onToggle = { viewModel.toggleService(serviceStatus) },
                            onChooseProfile = {
                                if (uiState.profiles.isEmpty()) viewModel.showAddProfileSheet()
                                else viewModel.showProfilePickerSheet()
                            },
                            onGroups = onOpenGroups,
                            onConnections = onOpenConnections,
                            onOpenNetworkQuality = onOpenNetworkQuality,
                            onOpenStun = onOpenStun,
                        )
                    }
                }
            }
            // Dynamic dashboard cards
            // Show cards when service is running OR if it's the Profiles card (always available)
            val serviceRunning = uiState.isStatusVisible

            // Filter cards based on availability
            val actuallyVisibleCards =
                uiState.visibleCards.filter { cardGroup ->
                    when {
                        // The remote dashboard only renders cards backed by the
                        // command protocol: profiles and system proxy are
                        // operations on the local device.
                        isRemote ->
                            cardGroup != CardGroup.Profiles &&
                                cardGroup != CardGroup.SystemProxy &&
                                serviceRunning &&
                                isCardAvailableWhenServiceRunning(cardGroup, uiState)

                        cardGroup == CardGroup.Profiles -> true // Profiles card is always available
                        else -> serviceRunning && isCardAvailableWhenServiceRunning(cardGroup, uiState)
                    }
                }.toSet()

            // Process cards to group half-width cards together
            val cardRenderItems =
                processCardsForRendering(
                    cardOrder = uiState.cardOrder,
                    visibleCards = actuallyVisibleCards,
                )

            items(cardRenderItems, key = { it.cards.joinToString("-") }) { item ->
                DashboardCardRenderer(item, uiState, viewModel, onOpenNewProfile)
            }
        }
    }
}

/**
 * Process cards for rendering, grouping consecutive cards of the same pair group into rows
 */
fun processCardsForRendering(
    cardOrder: List<CardGroup>,
    visibleCards: Set<CardGroup>,
): List<CardRenderItem> {
    val renderItems = mutableListOf<CardRenderItem>()
    val visibleOrderedCards = cardOrder.distinct().filter { visibleCards.contains(it) }

    var i = 0
    while (i < visibleOrderedCards.size) {
        val currentCard = visibleOrderedCards[i]
        val pairGroup = currentCard.pairGroup
        val nextCard = visibleOrderedCards.getOrNull(i + 1)

        if (pairGroup != null && nextCard?.pairGroup == pairGroup) {
            renderItems.add(
                CardRenderItem(
                    cards = listOf(currentCard, nextCard),
                    isRow = true,
                ),
            )
            i += 2
            continue
        }

        renderItems.add(
            CardRenderItem(
                cards = listOf(currentCard),
                isRow = false,
            ),
        )
        i++
    }

    return renderItems
}

/**
 * Determine if a service-dependent card has data available to display.
 * This function is only relevant when the service is running.
 * Note: Profiles card is always available and should not use this function.
 */
fun isCardAvailableWhenServiceRunning(cardGroup: CardGroup, uiState: DashboardUiState): Boolean = when (cardGroup) {
    CardGroup.ClashMode -> uiState.clashModeVisible
    CardGroup.UploadTraffic -> uiState.trafficVisible
    CardGroup.DownloadTraffic -> uiState.trafficVisible
    CardGroup.Debug -> true // Debug info is always available when service is running
    CardGroup.Connections -> uiState.trafficVisible
    CardGroup.SystemProxy -> uiState.systemProxyVisible
    CardGroup.Profiles -> true // This shouldn't be called for Profiles, but return true for safety
}
