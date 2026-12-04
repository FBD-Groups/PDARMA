package com.pda.app.ui.receivingentry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.ui.camera.CameraCapture
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.LocalAppStrings
import java.io.File

@Composable
fun LabelCaptureScreen(
    fixedCustomer: CustomerRef?,
    onBack: () -> Unit,
    onCaptured: (File) -> Unit,
    onManual: (String) -> Unit
) {
    val s = LocalAppStrings.current
    var manualOpen by rememberSaveable { mutableStateOf(false) }
    var tracking by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (tracking.isNotBlank()) {
            onManual(tracking.trim())
            tracking = ""
            manualOpen = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = onBack, trailing = fixedCustomerTrailing(fixedCustomer))
        StepBar(current = 0)
        CameraCapture(modifier = Modifier.weight(1f).fillMaxWidth(), onPhotoCaptured = onCaptured)
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (!manualOpen) {
                TextButton(onClick = { manualOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(s.rcv_manualTracking) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tracking,
                        onValueChange = { tracking = it },
                        label = { Text(s.rcv_trackingInput) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = submit, enabled = tracking.isNotBlank()) { Text(s.rcv_start) }
                }
            }
        }
    }
}
