package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.Capability

/** Letting someone into the family, next to you or from afar. Joining another family is in Settings. */
@Composable
internal fun AddSomeoneScreen(vm: AppViewModel, s: UiState) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Add someone", onBack = { vm.goBack() })
        if (s.identity?.enrolled == true) InviteSomeoneSection(vm, s)
        if (Capability.INVITE in s.remoteAddCan) RemoteInviteFounderCard(vm, s)
    }
}
