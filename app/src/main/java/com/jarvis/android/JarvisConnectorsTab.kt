package com.jarvis.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Private, device-local Connectors & Background Tools hub (`LINKS` tab).
 * All URLs, tokens, and linked Excel URIs stay encrypted on-device in Android Keystore.
 * Zero personal details are ever stored in this public repository.
 */
@Composable
internal fun JarvisLinksTab(
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var connectorState by remember { mutableStateOf(JarvisConnectorStore.load(context)) }
    var showAddConnector by remember { mutableStateOf(false) }
    var sheetAlias by remember { mutableStateOf("") }
    var testCell by remember { mutableStateOf("E4") }
    var testFind by remember { mutableStateOf("26") }
    var testReplace by remember { mutableStateOf("13") }
    var actionFeedback by remember { mutableStateOf<String?>(null) }

    val notifEnabled = JarvisNotificationListener.isEnabled(context)
    val notifCount = JarvisNotificationListener.count()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = JarvisColors.Cyan,
        unfocusedBorderColor = JarvisColors.Border,
        focusedTextColor = JarvisColors.Text,
        unfocusedTextColor = JarvisColors.Text,
        focusedLabelColor = JarvisColors.Cyan,
        unfocusedLabelColor = JarvisColors.Muted,
        cursorColor = JarvisColors.Cyan
    )

    val xlsxPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val alias = sheetAlias.trim().ifBlank { "sheet_${connectorState.spreadsheets.size + 1}" }
            val updated = connectorState.copy(
                spreadsheets = connectorState.spreadsheets.filterNot { it.uriString == uri.toString() } +
                    LinkedSpreadsheet(alias = alias, uriString = uri.toString())
            )
            JarvisConnectorStore.save(context, updated)
            connectorState = updated
            sheetAlias = ""
            actionFeedback = "Linked local spreadsheet “$alias” (persistent SAF access)."
            onStatusMessage("LINKED XLSX: $alias")
        }
    }

    // 1. Background Notification Monitor (ChatGPT / Gemini / WhatsApp)
    HudCard(borderColor = if (notifEnabled) JarvisColors.Emerald.copy(alpha = 0.45f) else JarvisColors.Border) {
        SectionHeader(
            title = "BACKGROUND APP CHECKER (NOTIFICATIONS)",
            badge = if (notifEnabled) "$notifCount CACHED" else "OFF",
            badgeColor = if (notifEnabled) JarvisColors.Emerald else JarvisColors.Amber
        )
        Text(
            "Lets JARVIS check whether ChatGPT, Gemini, WhatsApp, or any app posted an update WITHOUT opening the app. Notifications stay in temporary RAM only (never saved to disk or Git).",
            color = JarvisColors.Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, if (notifEnabled) JarvisColors.Emerald else JarvisColors.Cyan)
            ) {
                Text(
                    if (notifEnabled) "MANAGE ACCESS" else "ENABLE READER",
                    color = if (notifEnabled) JarvisColors.Emerald else JarvisColors.Cyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = {
                    JarvisNotificationListener.clear()
                    actionFeedback = "Cleared in-memory notification buffer."
                },
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, JarvisColors.Border)
            ) {
                Text("CLEAR BUFFER", color = JarvisColors.Muted, fontSize = 10.sp)
            }
        }
        val recent = JarvisNotificationListener.recent(3)
        if (recent.isNotEmpty()) {
            recent.forEach { n ->
                Text(
                    "• ${n.appLabel}: ${n.title} ${n.text}".trim().take(90),
                    color = JarvisColors.Text,
                    fontSize = 10.5.sp
                )
            }
        }
    }

    // 2. Local Excel (.xlsx) Background Editor (No Excel app launch needed!)
    HudCard(borderColor = if (connectorState.spreadsheets.isNotEmpty()) JarvisColors.Cyan.copy(alpha = 0.5f) else JarvisColors.Border) {
        SectionHeader(
            title = "BACKGROUND EXCEL (.XLSX) SHEETS",
            badge = "${connectorState.spreadsheets.size} LINKED",
            badgeColor = JarvisColors.Cyan
        )
        Text(
            "Link local .xlsx files once via Android's Storage Access Framework. Edit any cell in the background in milliseconds — e.g. say “Row 4 col 5 replace 26 with 13”.",
            color = JarvisColors.Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = sheetAlias,
                onValueChange = { sheetAlias = it.take(24) },
                modifier = Modifier.weight(1f),
                label = { Text("Nickname (e.g. abcd)") },
                singleLine = true,
                colors = fieldColors
            )
            Button(
                onClick = {
                    xlsxPicker.launch(
                        arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/octet-stream"
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = JarvisColors.Cyan, contentColor = JarvisColors.Bg)
            ) { Text("LINK .XLSX", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }

        connectorState.spreadsheets.forEach { sheet ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "📄 ${sheet.alias}",
                    color = JarvisColors.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    val res = JarvisXlsxEngine.readCellFromUri(context, Uri.parse(sheet.uriString), testCell)
                    actionFeedback = "[${sheet.alias}] ${res.message}"
                }) { Text("READ $testCell", color = JarvisColors.Cyan, fontSize = 10.sp) }
                TextButton(onClick = {
                    val updated = connectorState.copy(
                        spreadsheets = connectorState.spreadsheets.filterNot { it.id == sheet.id }
                    )
                    JarvisConnectorStore.save(context, updated)
                    connectorState = updated
                }) { Text("UNLINK", color = JarvisColors.Crimson, fontSize = 10.sp) }
            }
        }

        if (connectorState.spreadsheets.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = testCell,
                    onValueChange = { testCell = it.uppercase().take(6) },
                    modifier = Modifier.weight(0.9f),
                    label = { Text("Cell") },
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = testFind,
                    onValueChange = { testFind = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Find") },
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = testReplace,
                    onValueChange = { testReplace = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Replace") },
                    singleLine = true,
                    colors = fieldColors
                )
            }
            Button(
                onClick = {
                    val target = connectorState.spreadsheets.first()
                    val res = JarvisXlsxEngine.replaceInCellUri(
                        context,
                        Uri.parse(target.uriString),
                        testCell,
                        testFind,
                        testReplace
                    )
                    actionFeedback = "[${target.alias}] ${res.message}"
                    onStatusMessage(if (res.ok) "XLSX UPDATED" else "XLSX FAILED")
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = JarvisColors.Emerald, contentColor = JarvisColors.Bg)
            ) { Text("REPLACE IN ${connectorState.spreadsheets.first().alias.uppercase()}", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
        }
    }

    // 3. Encrypted App / API / MCP Connectors Hub
    HudCard {
        SectionHeader(
            title = "APP & TOOL CONNECTORS (ENCRYPTED)",
            badge = "${connectorState.connectors.count { it.enabled }} ACTIVE",
            badgeColor = JarvisColors.Emerald
        )
        Text(
            "Connect Google Sheets, Microsoft Excel Graph, ChatGPT/OpenAI tools, or any HTTPS webhook / MCP endpoint. All URLs and tokens are encrypted ONLY on your phone — nothing is ever exposed in this public repo.",
            color = JarvisColors.Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Button(
            onClick = { showAddConnector = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = JarvisColors.Cyan, contentColor = JarvisColors.Bg)
        ) { Text("+ ADD CONNECTOR / TOOL", fontWeight = FontWeight.Bold) }

        if (connectorState.connectors.isEmpty()) {
            Text(
                "No custom connectors added yet. Tap above to connect any HTTPS app or webhook.",
                color = JarvisColors.Muted,
                fontSize = 11.5.sp
            )
        }

        connectorState.connectors.forEach { conn ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = conn.enabled,
                    colors = CheckboxDefaults.colors(checkedColor = JarvisColors.Emerald, checkmarkColor = JarvisColors.Bg),
                    onCheckedChange = { enabled ->
                        val updated = connectorState.copy(
                            connectors = connectorState.connectors.map {
                                if (it.id == conn.id) it.copy(enabled = enabled) else it
                            }
                        )
                        JarvisConnectorStore.save(context, updated)
                        connectorState = updated
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(conn.name, color = JarvisColors.Text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${conn.kind.label} • ${conn.method}",
                        color = JarvisColors.Muted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                TextButton(onClick = {
                    actionFeedback = "Testing ${conn.name}…"
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { JarvisConnectorStore.invoke(conn, "ping") }
                        actionFeedback = res.fold(
                            onSuccess = { "[${conn.name}] OK: ${it.take(180)}" },
                            onFailure = { "[${conn.name}] FAIL: ${it.message}" }
                        )
                    }
                }) { Text("TEST", color = JarvisColors.Cyan, fontSize = 10.sp) }
                TextButton(onClick = {
                    val updated = connectorState.copy(
                        connectors = connectorState.connectors.filterNot { it.id == conn.id }
                    )
                    JarvisConnectorStore.save(context, updated)
                    connectorState = updated
                }) { Text("DEL", color = JarvisColors.Crimson, fontSize = 10.sp) }
            }
        }
    }

    actionFeedback?.let { msg ->
        HudCard(borderColor = JarvisColors.BorderGlow) {
            SectionHeader(title = "CONNECTOR STATUS")
            Text(msg, color = JarvisColors.Text, fontSize = 12.sp)
        }
    }

    if (showAddConnector) {
        AddConnectorDialog(
            onDismiss = { showAddConnector = false },
            onSave = { newConn ->
                val updated = connectorState.copy(connectors = connectorState.connectors + newConn)
                JarvisConnectorStore.save(context, updated)
                connectorState = updated
                showAddConnector = false
                actionFeedback = "Saved encrypted connector “${newConn.name}”."
                onStatusMessage("CONNECTOR ADDED: ${newConn.name}")
            }
        )
    }
}

@Composable
private fun AddConnectorDialog(
    onDismiss: () -> Unit,
    onSave: (JarvisConnector) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ConnectorKind.CUSTOM_WEBHOOK) }
    var url by remember { mutableStateOf("https://") }
    var method by remember { mutableStateOf("POST") }
    var headerName by remember { mutableStateOf("Authorization") }
    var secret by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = JarvisColors.Cyan,
        unfocusedBorderColor = JarvisColors.Border,
        focusedTextColor = JarvisColors.Text,
        unfocusedTextColor = JarvisColors.Text,
        focusedLabelColor = JarvisColors.Cyan,
        unfocusedLabelColor = JarvisColors.Muted,
        cursorColor = JarvisColors.Cyan
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = JarvisColors.Panel,
        title = {
            Text(
                "ADD PRIVATE CONNECTOR",
                color = JarvisColors.Cyan,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ConnectorKind.entries.forEach { k ->
                        QuickChip(text = k.label, active = kind == k, onClick = { kind = k })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.filter { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' }.take(28) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Connector ID (e.g. mysheet)") },
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("HTTPS Endpoint URL") },
                    singleLine = true,
                    colors = fieldColors
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("POST", "GET").forEach { m ->
                        QuickChip(text = m, active = method == m, onClick = { method = m })
                    }
                }
                OutlinedTextField(
                    value = headerName,
                    onValueChange = { headerName = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Auth Header Name (optional)") },
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Token / API Key (encrypted locally)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(120) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("What this tool does (optional)") },
                    singleLine = true,
                    colors = fieldColors
                )
                error?.let { Text(it, color = JarvisColors.Crimson, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    name.isBlank() -> error = "Enter a connector ID (letters, digits, - or _)."
                    !JarvisConnectorStore.isSafeHttpsUrl(url) -> error = "URL must start with https://"
                    else -> onSave(
                        JarvisConnector(
                            name = name.trim(),
                            kind = kind,
                            endpointUrl = url.trim(),
                            method = method,
                            authHeaderName = headerName.trim(),
                            authSecret = secret,
                            description = description.trim()
                        )
                    )
                }
            }) { Text("SAVE ENCRYPTED", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCEL", color = JarvisColors.Muted) }
        }
    )
}
