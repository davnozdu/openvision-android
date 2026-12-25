package com.davnozdu.openvision.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val dark = darkColorScheme(primary = Color(0xFFFFB95C), onPrimary = Color(0xFF452B00), primaryContainer = Color(0xFF633F00),
    onPrimaryContainer = Color(0xFFFFDDB5), background = Color(0xFF12110F), surface = Color(0xFF12110F))
private val light = lightColorScheme(primary = Color(0xFF835400), primaryContainer = Color(0xFFFFDDB5), onPrimaryContainer = Color(0xFF2A1800),
    background = Color(0xFFFCF9F5), surface = Color(0xFFFCF9F5))

@Composable fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) dark else light, content = content)
