package app.hscd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hscd.R

/** Bluetooth leaves room for this many bytes of name. */
const val MAX_NAME_BYTES = 15

/** First run: choose a name, then switch on. [onDone] gets null for the phone's own name. */
@Composable
fun SetupScreen(defaultName: String, onDone: (String?) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.app_full_name), color = MaterialTheme.colorScheme.secondary)
            Text(stringResource(R.string.setup_intro))
            Text(stringResource(R.string.setup_name), style = MaterialTheme.typography.titleLarge)

            Choice(!custom, defaultName, stringResource(R.string.setup_default)) { custom = false }
            Choice(custom, stringResource(R.string.setup_custom), null) { custom = true }
            if (custom) {
                NameField(name) { name = it }
            }

            Button(
                onClick = { onDone(if (custom) name.trim() else null) },
                enabled = !custom || name.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.setup_enable)) }
        }
    }
}

@Composable
fun NameField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.device_name)) },
        supportingText = if (value.toByteArray().size > MAX_NAME_BYTES) {
            { Text(stringResource(R.string.name_too_long)) }
        } else null,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun Choice(selected: Boolean, title: String, detail: String?, onClick: () -> Unit) {
    DefaultCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(selected, role = Role.RadioButton, onClick = onClick)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (detail != null) Text(detail)
            }
        }
    }
}
