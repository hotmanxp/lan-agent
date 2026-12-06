// ui/EditLanShareUrlDialog.kt — 编辑「局域网共享」地址
//
// 与 EditRemoteServiceDialog 同款三段式(initial / onDismiss / onConfirm),但只有一个字段:
// 这个入口是固定的单个服务,不需要名称 / 副标题 / 色条那一整套。
package io.github.hotmanxp.lanagent.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.github.hotmanxp.lanagent.R

@Composable
fun EditLanShareUrlDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var url by remember(initial) { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.service_lan_share_dialog_title)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.service_lan_share_field_url)) },
                placeholder = { Text(stringResource(R.string.service_lan_share_field_url_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                // 复用转码服务那套轻校验:缺 scheme 自动补 http://,合法性交给打开时判定。
                onClick = { onConfirm(normalizeServiceUrl(url)) },
                enabled = url.isNotBlank(),
            ) { Text(stringResource(R.string.dialog_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
