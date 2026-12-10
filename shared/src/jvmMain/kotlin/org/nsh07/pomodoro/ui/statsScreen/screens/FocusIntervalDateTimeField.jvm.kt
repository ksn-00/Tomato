/*
 * Copyright (c) 2025-2026 Nishant Mishra
 *
 * This file is part of Tomato - a minimalist pomodoro timer for Android.
 *
 * Tomato is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * Tomato is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even
 * the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Tomato.
 * If not, see <https://www.gnu.org/licenses/>.
 */

package org.nsh07.pomodoro.ui.statsScreen.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import tomato.shared.generated.resources.Res
import tomato.shared.generated.resources.focus_interval_format
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

private val intervalInput = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

@Composable
internal actual fun FocusIntervalDateTimeField(
    label: String,
    initialMillis: Long,
    zone: ZoneId,
    enabled: Boolean,
    isError: Boolean,
    onValueChange: (Long?) -> Unit
) {
    val initialText = remember(initialMillis, zone) {
        intervalInput.withZone(zone).format(Instant.ofEpochMilli(initialMillis))
    }
    var text by remember(initialText) { mutableStateOf(initialText) }

    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            val localTime = try {
                LocalDateTime.parse(it.trim(), intervalInput)
            } catch (_: DateTimeParseException) {
                null
            }
            onValueChange(
                if (it.trim() == initialText) initialMillis
                else localTime?.resolveIntervalTime(initialMillis, zone)
            )
        },
        label = { Text(label) },
        supportingText = { Text(stringResource(Res.string.focus_interval_format)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = enabled,
        isError = isError
    )
}
