package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.haige120.cloudreader.core.agent.AgentConnection
import io.github.haige120.cloudreader.core.agent.AgentState

/** Session-only pairing. The token must never enter saveable state or synced preferences. */
@Composable
fun AgentSettings(connection: AgentConnection) {
    val state by connection.state.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("ws://127.0.0.1:8765/reader") }
    var token by remember { mutableStateOf("") }
    var control by remember { mutableStateOf(false) }
    val connected = state == AgentState.READING || state == AgentState.CONTROL || state == AgentState.CONNECTING
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Agent access", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Text(when (state) {
                    AgentState.OFF -> "OpenClaw and MCP · Off"
                    AgentState.CONNECTING -> "Connecting…"
                    AgentState.READING -> "Connected · Read only"
                    AgentState.CONTROL -> "Connected · Can open books and change progress"
                    AgentState.INVALID -> "Check the server address and pairing token."
                    AgentState.DISCONNECTED -> "Disconnected · Check the companion and token."
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = {
                if (connected) connection.disconnect()
                expanded = !connected && !expanded
                if (!expanded) { token = ""; control = false }
            }) { Text(if (connected) "Disconnect" else if (expanded) "Cancel" else "Set up MCP") }
        }
        if (expanded && !connected) {
            Text("Your paired agent can see every title, book ID, last opened time and reading position for this session. Book text and chats stay private.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(address, { address = it }, label = { Text("Companion address") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Pairing token") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Allow opening books and changing progress", Modifier.weight(1f))
                Switch(control, { control = it }, Modifier.semantics { contentDescription = "Allow agent control" })
            }
            Button(onClick = {
                connection.connect(address.trim(), token.trim(), control)
                token = ""
                control = false
                expanded = false
            }, enabled = address.isNotBlank() && token.isNotBlank()) { Text("Connect agent") }
        }
    }
}
