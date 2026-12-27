package io.nekohasekai.sfa.compose.screen.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.compose.navigation.NewProfileArgs

@Composable
internal fun DashboardCardRenderer(
    item: CardRenderItem,
    uiState: DashboardUiState,
    viewModel: DashboardViewModel,
    onOpenNewProfile: (NewProfileArgs) -> Unit,
) {
    // The renderer receives visible cards in the user's saved order. A pair can
    // also be split or reversed in the dashboard editor.
    when (item.cards.first()) {
        CardGroup.ClashMode -> ClashModeCard(uiState.clashModes, uiState.selectedClashMode, viewModel::selectClashMode)
        CardGroup.UploadTraffic, CardGroup.DownloadTraffic -> NetworkSpeedCard(uiState, item.cards)
        CardGroup.Debug, CardGroup.Connections -> {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (item.isRow && maxWidth >= 330.dp * LocalDensity.current.fontScale) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        item.cards.forEach { StatCard(it, uiState, Modifier.weight(1f)) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item.cards.forEach { StatCard(it, uiState, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
        CardGroup.SystemProxy -> SystemProxyCard(
            enabled = uiState.systemProxyEnabled,
            isSwitching = uiState.systemProxySwitching,
            onToggle = viewModel::toggleSystemProxy,
        )
        CardGroup.Profiles -> {
            ProfilesCard(
                profiles = uiState.profiles,
                selectedProfileId = uiState.selectedProfileId,
                isLoading = uiState.isLoading,
                showAddProfileSheet = uiState.showAddProfileSheet,
                showProfilePickerSheet = uiState.showProfilePickerSheet,
                updatingProfileId = uiState.updatingProfileId,
                updatedProfileId = uiState.updatedProfileId,
                onProfileSelected = viewModel::selectProfile,
                onProfileEdit = viewModel::editProfile,
                onProfileDelete = viewModel::deleteProfile,
                onProfileShare = viewModel::shareProfile,
                onProfileShareURL = viewModel::shareProfileURL,
                onProfileUpdate = viewModel::updateProfile,
                onProfileMove = viewModel::moveProfile,
                onShowAddProfileSheet = viewModel::showAddProfileSheet,
                onHideAddProfileSheet = viewModel::hideAddProfileSheet,
                onShowProfilePickerSheet = viewModel::showProfilePickerSheet,
                onHideProfilePickerSheet = viewModel::hideProfilePickerSheet,
                onOpenNewProfile = onOpenNewProfile,
            )
        }
    }
}

@Composable
private fun StatCard(group: CardGroup, state: DashboardUiState, modifier: Modifier) {
    if (group == CardGroup.Debug) {
        DebugCard(state.memory, state.goroutines, modifier)
    } else {
        ConnectionsCard(state.connectionsIn, state.connectionsOut, modifier)
    }
}
