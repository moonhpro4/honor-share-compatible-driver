package app.hscd

import app.hscd.ui.BrandCard
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import app.hscd.utils.Diag
import app.hscd.utils.checkBluetoothPermissions
import app.hscd.services.GattServerService
import app.hscd.ui.NameField
import androidx.compose.material3.TextButton
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.hscd.ui.DefaultCard
import app.hscd.ui.theme.HscdTheme
import java.io.File

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HscdTheme {
                SettingsActivityContent()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsActivityContent() {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val settings = remember(activity) { AppSettings(context) }

    var deviceNameValue by remember {
        mutableStateOf(settings.deviceName)
    }

    var verboseValue by remember {
        mutableStateOf(settings.verbose)
    }

    var autoAcceptValue by remember {
        mutableStateOf(settings.autoAccept)
    }

    var brandCodeValue by remember { mutableStateOf(settings.brandCode) }

    var honorIconValue by remember {
        mutableStateOf(settings.honorIcon)
    }

    var honorBrandValue by remember {
        mutableStateOf(settings.honorBrand?.toString().orEmpty())
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(text = stringResource(R.string.title_activity_settings)) },
            actions = {
                IconButton(onClick = {
                    val nameValue = deviceNameValue
                    if (nameValue.isBlank() || nameValue == AppSettings.defaultDeviceName(context)) {
                        settings.useDefaultDeviceName()
                    } else {
                        settings.deviceName = nameValue.trim()
                    }

                    settings.verbose = verboseValue
                    settings.autoAccept = autoAcceptValue
                    settings.honorIcon = honorIconValue
                    settings.brandCode = brandCodeValue
                    settings.honorBrand = honorBrandValue.toIntOrNull()

                    if (settings.enabled && context.checkBluetoothPermissions()) {
                        GattServerService.refresh(context)
                    }
                    activity?.finish()
                }) {
                    Icon(
                        imageVector = Icons.Outlined.Check, contentDescription = "Save"
                    )
                }
            })
    }) { innerPadding ->
        val listState = rememberLazyListState()

        LazyColumn(
            modifier = Modifier.padding(innerPadding),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            item {
                DefaultCard {
                    Column(modifier = Modifier.padding(16.dp)) {
                        NameField(deviceNameValue) { deviceNameValue = it }
                        TextButton(onClick = {
                            deviceNameValue = AppSettings.defaultDeviceName(context)
                        }) { Text(stringResource(R.string.use_default_name)) }
                    }
                }
            }
            item {
                DefaultCard {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.verbose_name),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(modifier = Modifier.weight(1.0f))
                        Switch(checked = verboseValue, onCheckedChange = {
                            verboseValue = it
                        })
                    }
                }
            }
            item {
                DefaultCard {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.auto_accept_name),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(modifier = Modifier.weight(1.0f))
                        Switch(checked = autoAcceptValue, onCheckedChange = {
                            autoAcceptValue = it
                        })
                    }
                }
            }
            item { BrandCard(brandCodeValue) { brandCodeValue = it } }
            item {
                DefaultCard {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1.0f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.honor_icon),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(text = stringResource(R.string.honor_icon_desc))
                        }
                        Switch(checked = honorIconValue, onCheckedChange = {
                            honorIconValue = it
                        })
                    }
                    if (honorIconValue) {
                        OutlinedTextField(
                            value = honorBrandValue,
                            onValueChange = { v -> honorBrandValue = v.filter { it in '0'..'9' }.take(3) },
                            label = { Text(stringResource(R.string.honor_number)) },
                            supportingText = { Text(stringResource(R.string.honor_number_desc)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        )
                    }
                }
            }
            item {
                DefaultCard(onClick = { Diag.share(context) }) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.share_report),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.share_report_desc),
                            )
                        }
                    }
                }
            }
        }
    }
}