// data/LanShareRepository.kt — 「局域网共享」入口地址持久化
//
// 单独一个 DataStore:它只有一个值(地址),和卡片清单 / 远程服务清单都不共用 ——
// 那些是列表 schema,混进一个单值会让两边互相牵制。
package io.github.hotmanxp.lanagent.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.lanShareDataStore by preferencesDataStore(name = "lan_agent_lan_share")
private val LAN_SHARE_URL = stringPreferencesKey("lan_share_url")

/**
 * 默认地址:本机正在跑的 `lan-share`(`~/code/lan-share`,`node server.js` 默认 8876)。
 *
 * 局域网 IP 会随 DHCP 变,所以地址可编辑 —— 换 IP 后在卡片上改一次即可,
 * 不用等发版。
 */
const val DEFAULT_LAN_SHARE_URL = "http://192.168.101.61:8876/"

/** 共享服务地址 Flow;未设置过(或存的是空串)= [DEFAULT_LAN_SHARE_URL]。 */
fun Context.lanShareUrlFlow(): Flow<String> = lanShareDataStore.data.map { prefs ->
    prefs[LAN_SHARE_URL]?.takeIf { it.isNotBlank() } ?: DEFAULT_LAN_SHARE_URL
}

/** 写入共享服务地址。调用方负责补 scheme(见 `ui/EditRemoteServiceDialog.kt` 的 `normalizeServiceUrl`)。 */
suspend fun Context.saveLanShareUrl(url: String) {
    lanShareDataStore.edit { prefs -> prefs[LAN_SHARE_URL] = url }
}
