package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.Connect
import me.rerere.hugeicons.stroke.FingerPrint
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Route01
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.workspace.SshEnvironment
import me.rerere.workspace.ssh.SshHostKey
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlinx.coroutines.launch

@Composable
fun WorkspaceSshEditorPage(id: String?) {
    val navController = LocalNavController.current
    val vm: WorkspaceSshEditorVM = koinViewModel(key = "ssh-editor-$id", parameters = { parametersOf(id) })
    val state by vm.state.collectAsStateWithLifecycle()
    // 测试连接和保存针对开始时的表单快照, 期间锁定表单
    val editable = !state.busy

    LaunchedEffect(state.saved) {
        if (state.saved) navController.popBackStack()
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun copyCommand(action: suspend () -> Result<String>) {
        scope.launch {
            action()
                .onSuccess {
                    context.writeClipboardText(it)
                    Toast.makeText(context, R.string.workspace_detail_ssh_copied, Toast.LENGTH_SHORT).show()
                }
                .onFailure {
                    Toast.makeText(
                        context,
                        it.message ?: context.getString(R.string.workspace_detail_ssh_copy_failed),
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.isNew) stringResource(R.string.workspace_ssh_editor_title_new) else stringResource(R.string.workspace_ssh_editor_title_edit)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = vm::save, enabled = !state.busy) {
                        Icon(HugeIcons.Tick02, contentDescription = stringResource(R.string.workspace_ssh_editor_save))
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_basic)) }) {
                    formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_name)) }) {
                        OutlinedTextField(
                            enabled = editable,
                            value = state.name,
                            onValueChange = { value -> vm.update { it.copy(name = value) } },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(stringResource(R.string.workspace_ssh_editor_name_placeholder)) },
                            singleLine = true,
                        )
                    }
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_connection)) }) {
                    formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_host)) }) {
                        OutlinedTextField(
                            enabled = editable,
                            value = state.host,
                            onValueChange = { value -> vm.update { it.copy(host = value.trim()) } },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(stringResource(R.string.workspace_ssh_editor_host_placeholder)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                    }
                    formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_port)) }) {
                        OutlinedTextField(
                            enabled = editable,
                            value = state.port,
                            onValueChange = { value ->
                                vm.update { it.copy(port = value.filter(Char::isDigit).take(5)) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                    formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_username)) }) {
                        OutlinedTextField(
                            enabled = editable,
                            value = state.username,
                            onValueChange = { value -> vm.update { it.copy(username = value.trim()) } },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }
            }

            item {
                JumpHostSection(
                    jump = state.jumpHost,
                    enabled = editable,
                    onUpdate = { transform -> vm.update { it.copy(jumpHost = transform(it.jumpHost)) } },
                )
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_working_dir)) }) {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_remote_dir)) },
                        supportingContent = { Text(stringResource(R.string.workspace_ssh_editor_remote_dir_desc)) },
                    ) {
                        OutlinedTextField(
                            enabled = editable,
                            value = state.remoteDir,
                            onValueChange = { value -> vm.update { it.copy(remoteDir = value.trim()) } },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("/home/user/project") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                    }
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_security)) }) {
                    // 经跳板机时分别显示跳板机与目标主机的指纹
                    hostKeyItem(
                        title = if (state.jumpHost.enabled) R.string.workspace_ssh_editor_target_host_key else R.string.workspace_ssh_editor_host_key,
                        hostKey = state.hostKey,
                    )
                    if (state.jumpHost.enabled) {
                        hostKeyItem(title = R.string.workspace_ssh_editor_jump_host_key, hostKey = state.jumpHost.hostKey)
                    }
                }
            }

            item {
                ProbeSection(
                    state = state,
                    onTest = vm::testConnection,
                )
            }
            item {
                CardGroup(title = { Text(stringResource(R.string.workspace_detail_ssh_setup)) }) {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_setup)) },
                        supportingContent = { Text(stringResource(R.string.workspace_detail_ssh_hint)) },
                        leadingContent = { CardGroupIcon(HugeIcons.CloudServer) },
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { copyCommand { vm.setupCommand(SshEnvironment.TERMUX) } },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.workspace_detail_ssh_setup_termux)) }
                            OutlinedButton(
                                onClick = { copyCommand { vm.setupCommand(SshEnvironment.LINUX) } },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.workspace_detail_ssh_setup_linux)) }
                        }
                    }
                    formItem(
                        headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_reconnect)) },
                        supportingContent = { Text(stringResource(R.string.workspace_detail_ssh_reconnect_hint)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Connect) },
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { copyCommand { vm.reconnectCommand(SshEnvironment.TERMUX) } },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.workspace_detail_ssh_reconnect_termux)) }
                            OutlinedButton(
                                onClick = { copyCommand { vm.reconnectCommand(SshEnvironment.LINUX) } },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.workspace_detail_ssh_reconnect_linux)) }
                        }
                    }
                    formItem(
                        headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_import_key)) },
                        supportingContent = { Text(stringResource(R.string.workspace_detail_ssh_import_key_hint)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Key01) },
                    ) {
                        Button(
                            onClick = { copyCommand(vm::importPublicKeyCommand) },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.workspace_detail_ssh_import_key_action)) }
                    }
                    item(
                        headlineContent = { Text(stringResource(R.string.ssh_key_page_title)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Key01) },
                        onClick = { navController.navigate(Screen.SshKey) },
                    )
                }
            }
        }
    }

    state.error?.let { error ->
        val message = when (error) {
            is SshEditorError.Resource -> stringResource(error.id)
            is SshEditorError.Message -> error.text
        }
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(
                    if (state.canSaveAnyway) {
                        stringResource(R.string.workspace_ssh_editor_connect_failed)
                    } else {
                        stringResource(R.string.workspace_ssh_editor_error)
                    }
                ) },
            text = {
                Text(
                    if (state.canSaveAnyway) stringResource(R.string.workspace_ssh_editor_save_anyway_message, message) else message
                )
            },
            confirmButton = {
                if (state.canSaveAnyway) {
                    TextButton(onClick = vm::saveAnyway) { Text(stringResource(R.string.workspace_ssh_editor_save_anyway)) }
                } else {
                    TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.confirm)) }
                }
            },
            dismissButton = if (state.canSaveAnyway) {
                { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.cancel)) } }
            } else {
                null
            },
        )
    }
}

@Composable
private fun JumpHostSection(
    jump: JumpHostForm,
    enabled: Boolean,
    onUpdate: ((JumpHostForm) -> JumpHostForm) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_jump_host)) }) {
        switchItem(
            checked = jump.enabled,
            onCheckedChange = { checked -> onUpdate { it.copy(enabled = checked) } },
            enabled = enabled,
            leadingContent = { CardGroupIcon(HugeIcons.Route01) },
            headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_jump_host_enable)) },
            supportingContent = { Text(stringResource(R.string.workspace_ssh_editor_jump_host_enable_desc)) },
        )
        if (!jump.enabled) return@CardGroup
        formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_host)) }) {
            OutlinedTextField(
                enabled = enabled,
                value = jump.host,
                onValueChange = { value -> onUpdate { it.copy(host = value.trim()) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("bastion.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        }
        formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_port)) }) {
            OutlinedTextField(
                enabled = enabled,
                value = jump.port,
                onValueChange = { value -> onUpdate { it.copy(port = value.filter(Char::isDigit).take(5)) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        formItem(headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_username)) }) {
            OutlinedTextField(
                enabled = enabled,
                value = jump.username,
                onValueChange = { value -> onUpdate { it.copy(username = value.trim()) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

private fun CardGroupScope.hostKeyItem(@StringRes title: Int, hostKey: SshHostKey?) = item(
    leadingContent = { CardGroupIcon(HugeIcons.FingerPrint) },
    headlineContent = { Text(stringResource(title)) },
    supportingContent = {
        if (hostKey == null) {
            Text(stringResource(R.string.workspace_ssh_editor_host_key_unconfirmed))
        } else {
            Text(
                text = "${hostKey.type}\n${hostKey.fingerprint}",
                fontFamily = FontFamily.Monospace,
            )
        }
    },
)

@Composable
private fun ProbeSection(
    state: WorkspaceSshEditorState,
    onTest: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalButton(
            onClick = onTest,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.testing) {
                LoadingIndicator(modifier = Modifier.size(ButtonDefaults.IconSize))
            } else {
                Icon(HugeIcons.Connect, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            }
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(
                if (state.testing) {
                    stringResource(R.string.workspace_ssh_editor_connecting)
                } else {
                    stringResource(R.string.workspace_ssh_editor_test)
                }
            )
        }
        state.probeResult?.let { result ->
            CardGroup(title = { Text(stringResource(R.string.workspace_ssh_editor_connected)) }) {
                item(
                    leadingContent = { CardGroupIcon(HugeIcons.CloudServer) },
                    headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_shell)) },
                    supportingContent = { Text(result.shell) },
                )
                item(
                    leadingContent = { CardGroupIcon(HugeIcons.Folder01) },
                    headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_working_dir)) },
                    supportingContent = {
                        Text(
                            when {
                                state.remoteDir.isBlank() || state.remoteDir == result.homeDir ->
                                    stringResource(R.string.workspace_ssh_editor_home_dir, result.homeDir)
                                result.remoteDirExists -> state.remoteDir
                                else -> stringResource(R.string.workspace_ssh_editor_dir_missing, state.remoteDir)
                            }
                        )
                    },
                )
            }
        }
    }
}
