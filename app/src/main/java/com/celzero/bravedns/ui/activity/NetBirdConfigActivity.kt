/*
 * Copyright 2027 RethinkDNS and its authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.celzero.bravedns.ui.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.celzero.bravedns.R
import com.celzero.bravedns.data.AppConfig
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.service.ProxyManager
import com.celzero.bravedns.ui.BaseActivity
import com.celzero.bravedns.ui.compose.RethinkTheme
import com.celzero.bravedns.util.Themes
import com.celzero.bravedns.util.Themes.Companion.getCurrentTheme
import com.celzero.firestack.backend.NetBirdConfig
import com.celzero.firestack.intra.Intra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File

class NetBirdConfigActivity : BaseActivity() {
    private val persistentState by inject<PersistentState>()
    private val appConfig by inject<AppConfig>()

    override fun onCreate(savedInstanceState: Bundle?) {
        theme.applyStyle(getCurrentTheme(isDarkThemeOn(), persistentState.theme), true)
        super.onCreate(savedInstanceState)
        setContent {
            RethinkTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    NetBirdConfigScreen()
                }
            }
        }
    }

    private fun Context.isDarkThemeOn(): Boolean {
        return resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    @Composable
    private fun NetBirdConfigScreen() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        var deviceName by remember { mutableStateOf(persistentState.netbirdDeviceName) }
        var managementURL by remember { mutableStateOf(persistentState.netbirdManagementURL) }
        var setupKey by remember { mutableStateOf(persistentState.netbirdSetupKey) }
        var email by remember { mutableStateOf(persistentState.netbirdLoginEmail) }
        var routeAll by remember { mutableStateOf(persistentState.netbirdAllApps) }
        var enabled by remember { mutableStateOf(appConfig.isNetBirdEnabled()) }
        var busy by remember { mutableStateOf(false) }
        var waiting by remember { mutableStateOf(false) }
        var statusMessage by remember { mutableStateOf("") }

        fun saveFields() {
            persistentState.netbirdDeviceName = deviceName.trim()
            persistentState.netbirdManagementURL = managementURL.trim()
            persistentState.netbirdSetupKey = setupKey.trim()
        }

        fun buildConfig(): NetBirdConfig {
            val dir = File(context.filesDir, "netbird")
            dir.mkdirs()
            val cfg = NetBirdConfig()
            cfg.setDeviceName(deviceName.trim().ifBlank { "Rethink-${android.os.Build.MODEL}" })
            cfg.setManagementURL(managementURL.trim())
            cfg.setSetupKey(setupKey.trim())
            cfg.setConfigPath(File(dir, "netbird.json").absolutePath)
            cfg.setStatePath(File(dir, "state.json").absolutePath)
            return cfg
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.netbird_config_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = stringResource(R.string.netbird_description),
                style = MaterialTheme.typography.bodyMedium,
            )

            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it },
                label = { Text(stringResource(R.string.netbird_device_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            )
            OutlinedTextField(
                value = managementURL,
                onValueChange = { managementURL = it },
                label = { Text(stringResource(R.string.netbird_management_url)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            )
            OutlinedTextField(
                value = setupKey,
                onValueChange = { setupKey = it },
                label = { Text(stringResource(R.string.netbird_setup_key)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        saveFields()
                        appConfig.setNetBird(true)
                        enabled = true
                        statusMessage = ""
                    },
                    enabled = !busy,
                ) {
                    Text(stringResource(R.string.netbird_save_connect))
                }
                OutlinedButton(
                    onClick = {
                        appConfig.setNetBird(false)
                        enabled = false
                        statusMessage = ""
                    },
                    enabled = enabled && !busy,
                ) {
                    Text(stringResource(R.string.netbird_disable))
                }
            }

            Button(
                onClick = {
                    saveFields()
                    busy = true
                    waiting = false
                    statusMessage = ""
                    val cfg = buildConfig()
                    scope.launch {
                        try {
                            val supported = withContext(Dispatchers.IO) {
                                Intra.netBirdIsSSOSupported(cfg)
                            }
                            if (!supported) {
                                statusMessage = context.getString(R.string.netbird_sso_unsupported)
                                return@launch
                            }
                            val login = withContext(Dispatchers.IO) {
                                Intra.netBirdStartLogin(cfg)
                            }
                            val uri = login.verificationURIComplete().ifBlank {
                                login.verificationURI()
                            }
                            val code = login.userCode()
                            if (uri.isNotBlank()) {
                                withContext(Dispatchers.Main) {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                                }
                            }
                            statusMessage =
                                if (code.isNotBlank()) "Code: $code" else context.getString(R.string.netbird_sso_waiting)
                            waiting = true
                            val signedIn = withContext(Dispatchers.IO) { login.await() }
                            runCatching { login.close() }
                            persistentState.netbirdLoginEmail = signedIn
                            email = signedIn
                            saveFields()
                            appConfig.setNetBird(true)
                            enabled = true
                            statusMessage = context.getString(R.string.netbird_signed_in_as, signedIn)
                        } catch (e: Exception) {
                            statusMessage = context.getString(
                                R.string.netbird_could_not_start_sso,
                                e.message ?: "error",
                            )
                        } finally {
                            busy = false
                            waiting = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.netbird_sign_in_sso))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = routeAll,
                    onCheckedChange = {
                        routeAll = it
                        appConfig.setNetBirdAllApps(it)
                    },
                    enabled = enabled && !busy,
                )
                Text(stringResource(R.string.netbird_route_all_apps))
            }

            OutlinedButton(
                onClick = {
                    context.startActivity(
                        WgIncludeAppsActivity.newIntent(
                            context,
                            ProxyManager.ID_NETBIRD_BASE,
                            ProxyManager.NETBIRD_PROXY_NAME,
                        )
                    )
                },
                enabled = enabled && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.netbird_manage_apps))
            }

            if (waiting) {
                Text(
                    text = stringResource(R.string.netbird_sso_waiting),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (statusMessage.isNotBlank()) {
                Text(text = statusMessage, style = MaterialTheme.typography.bodyMedium)
            }
            if (email.isNotBlank()) {
                Text(
                    text = stringResource(R.string.netbird_signed_in_as, email),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
