package com.athena.bayerlab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onDiagnostics: () -> Unit,
    flash: Boolean,
    onFlash: (Boolean) -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(OneUi.Screen)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
    ) {
        PageHeader("Settings", onBack)

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Camera")
            GroupCard {
                UiRow(
                    icon = if (flash) Icons.FlashOn else Icons.FlashOff,
                    tint = OneUi.Amber,
                    title = "Flash",
                    subtitle = if (flash) "On for each photo" else "Off",
                    trailing = {
                        Switch(
                            checked = flash,
                            onCheckedChange = onFlash,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = OneUi.Blue,
                                uncheckedThumbColor = Color(0xFFB0B0B5),
                                uncheckedTrackColor = OneUi.CardHigh,
                                uncheckedBorderColor = OneUi.Line
                            )
                        )
                    }
                )
                RowLine()
                UiRow(
                    icon = Icons.Image,
                    tint = OneUi.Green,
                    title = "Save photos to",
                    subtitle = "Pictures/BayerLab"
                )
            }

            SectionTitle("Tools")
            GroupCard {
                UiRow(
                    icon = Icons.Tune,
                    tint = OneUi.Blue,
                    title = "Advanced diagnostics",
                    subtitle = "Camera2 RAW, raw file viewer",
                    onClick = onDiagnostics
                )
            }

            SectionTitle("About")
            GroupCard {
                UiRow(
                    icon = Icons.Info,
                    tint = OneUi.Sub,
                    title = "BayerLab",
                    subtitle = "Version 1.0  ·  Galaxy A26 5G"
                )
            }

            Text(
                "Made for Bayer research on the Galaxy A26 5G.",
                color = OneUi.Sub,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 24.dp)
            )
            Box(Modifier.fillMaxWidth().padding(bottom = 10.dp))
        }
    }
}
