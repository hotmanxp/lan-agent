// ui/EditDesktopHostDialog.kt — 添加 / 编辑「桌面端」对话框
package io.github.hotmanxp.lanagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hotmanxp.lanagent.R
import io.github.hotmanxp.lanagent.data.normalizeDesktopUrl
import io.github.hotmanxp.lanagent.model.DesktopHost

/** 色条候选(与 EditRemoteServiceDialog 同一套)。 */
private val desktopAccentChoices = listOf(
    0xFF1677FF, 0xFF52C41A, 0xFF722ED1, 0xFFFA8C16, 0xFF13C2C2, 0xFFEB2F96,
).map { it.toInt() }

/**
 * 登记一台桌面端。
 *
 * [DesktopHost.baseUrl] 填桌面端设置页「局域网共享」里显示的那个地址 ——
 * 形如 `http://192.168.101.61:9303`。缺 scheme 时自动补 `http://`(局域网
 * 上基本不会跑 https,这个默认 99% 是对的)。
 */
@Composable
fun EditDesktopHostDialog(
    initial: DesktopHost?,
    onDismiss: () -> Unit,
    onConfirm: (DesktopHost) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var accent by remember { mutableIntStateOf(initial?.accent ?: desktopAccentChoices.first()) }

    val canSave = name.isNotBlank() && baseUrl.isNotBlank()
    val isEdit = initial != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.desktop_dialog_edit_title else R.string.desktop_dialog_add_title
                )
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.desktop_dialog_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text(stringResource(R.string.desktop_dialog_field_url)) },
                    placeholder = { Text(stringResource(R.string.desktop_dialog_field_url_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = { Text(stringResource(R.string.desktop_dialog_field_url_hint2)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    text = stringResource(R.string.desktop_dialog_field_accent),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    desktopAccentChoices.forEach { choice ->
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .background(Color(choice), RoundedCornerShape(13.dp))
                                .clickable { accent = choice },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (choice == accent) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .background(Color.White, RoundedCornerShape(5.dp))
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        DesktopHost(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            name = name.trim(),
                            baseUrl = normalizeDesktopUrl(baseUrl),
                            accent = accent,
                        )
                    )
                },
                enabled = canSave,
            ) { Text(stringResource(R.string.dialog_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}
