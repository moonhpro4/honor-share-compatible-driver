package app.hscd.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.hscd.R
import app.hscd.utils.Brand
import app.hscd.utils.Brands

/**
 * How other HSCD phones draw this one.
 * @param code the chosen code, or null to go by the phone's own brand
 */
@Composable
fun BrandCard(
    code: Int?, detected: Brand? = remember { Brands.detectThisPhone() }, onChange: (Int?) -> Unit
) {
    var choosing by remember { mutableStateOf(false) }
    var unsupported by remember { mutableStateOf(false) }
    val shown = Brands.byCode(code ?: detected?.takeIf { !it.hidden }?.code)

    DefaultCard {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.brand_title), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                DeviceAvatar(shown?.name)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        if (shown != null) stringResource(R.string.brand_code, shown.name, shown.code)
                        else stringResource(R.string.brand_plug)
                    )
                    Text(
                        "${Build.MANUFACTURER} ${Build.MODEL}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (shown == null) {
                if (unsupported) Text(stringResource(R.string.brand_unsupported))
                Button(onClick = {
                    if (detected != null) onChange(detected.code) else unsupported = true
                }) { Text(stringResource(R.string.brand_check)) }
            }
            if (code != null) {
                Text(stringResource(R.string.brand_save), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.brand_choose)) }
        }
    }

    if (choosing) {
        BrandDialog(code, onDismiss = { choosing = false }) {
            onChange(it)
            choosing = false
        }
    }
}

@Composable
private fun BrandDialog(code: Int?, onDismiss: () -> Unit, onPick: (Int?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val found = Brands.all.sortedBy { it.code }.filter {
        query.isBlank() || it.name.contains(query.trim(), true) || it.code.toString() == query.trim()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.brand_choose)) },
        text = {
            Column {
                OutlinedTextField(
                    query, { query = it },
                    label = { Text(stringResource(R.string.brand_search)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
                LazyColumn {
                    item { Choice(stringResource(R.string.brand_auto), "", code == null) { onPick(null) } }
                    items(found, key = { it.code }) { b ->
                        Choice(b.name, "${b.code}", code == b.code) { onPick(b.code) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
private fun Choice(name: String, code: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp)
    ) {
        Text(name, color = color, modifier = Modifier.weight(1f))
        Text(code, color = color)
    }
}
