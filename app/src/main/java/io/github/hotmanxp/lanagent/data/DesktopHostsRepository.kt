// data/DesktopHostsRepository.kt — 「桌面端」清单 DataStore 持久化
//
// 和 CardRepository / RemoteServicesRepository 同款形态:一个 JSON 串整体读写。
// 没有种子 —— 桌面机的地址只有用户知道(桌面端设置页「局域网共享」里显示
// 的那个),App 不会自己去扫局域网。
package io.github.hotmanxp.lanagent.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.hotmanxp.lanagent.model.DesktopHost
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.desktopHostsDataStore by preferencesDataStore(name = "lan_agent_desktop_hosts")
private val DESKTOP_HOSTS_KEY = stringPreferencesKey("desktop_hosts_json")
private val desktopHostsSerializer = ListSerializer(DesktopHost.serializer())
private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** 桌面端清单 Flow;没落盘过就是空清单。 */
fun Context.desktopHostsFlow(): Flow<List<DesktopHost>> = desktopHostsDataStore.data.map { prefs ->
    val raw = prefs[DESKTOP_HOSTS_KEY]
    if (raw.isNullOrBlank()) {
        emptyList()
    } else {
        runCatching { json.decodeFromString(desktopHostsSerializer, raw) }
            .getOrElse { emptyList() }
    }
}

/** 整体覆盖写入。写入失败不会污染上一份(DataStore edit 是原子的)。 */
suspend fun Context.saveDesktopHosts(hosts: List<DesktopHost>) {
    desktopHostsDataStore.edit { prefs ->
        prefs[DESKTOP_HOSTS_KEY] = json.encodeToString(desktopHostsSerializer, hosts)
    }
}

/** 清空清单(用户把桌面端都删了)。 */
suspend fun Context.resetDesktopHosts() {
    desktopHostsDataStore.edit { it.remove(DESKTOP_HOSTS_KEY) }
}
