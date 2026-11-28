package com.mindtype.ai.keyboard.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun VoiceInputDrawerLayout(
    hasMicPermission: Boolean,
    isListening: Boolean,
    rmsDb: Float,
    partialText: String,
    errorMessage: String?,
    onToggleListening: () -> Unit,
    onRequestPermission: () -> Unit,
    onBackToQwerty: () -> Unit
) {
    // Normalize SpeechRecognizer rmsdB (-2f..10f) to a smooth 1.0f..1.35f pulse scale
    val normalizedLevel = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    val pulseScale by animateFloatAsState(
        targetValue = if (isListening) 1.0f + (normalizedLevel * 0.35f) else 1.0f,
        label = "micPulse"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(230.dp)
            .padding(6.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBackToQwerty,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF26262E)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text("← ABC", color = Color.White, fontSize = 13.sp)
            }

            Text(
                text = if (isListening) "Listening..." else "Voice Typing",
                color = if (isListening) Color(0xFF8C9EFF) else Color.LightGray,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.width(56.dp))
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (!hasMicPermission) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF2B1E24),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Microphone Permission Required",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Allow microphone access in MindType AI to use voice typing.",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onRequestPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF536DFE))
                    ) {
                        Text("Grant Mic Permission", color = Color.White, fontSize = 13.sp)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Live transcript / status text
                Text(
                    text = when {
                        partialText.isNotBlank() -> partialText
                        !errorMessage.isNullOrBlank() -> errorMessage
                        isListening -> "Speak now..."
                        else -> "Tap the microphone to start speaking"
                    },
                    color = when {
                        partialText.isNotBlank() -> Color.White
                        !errorMessage.isNullOrBlank() -> Color(0xFFFF8A80)
                        else -> Color.Gray
                    },
                    fontSize = 14.sp,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )

                // Animated Mic / Stop Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(84.dp)
                ) {
                    if (isListening) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .scale(pulseScale)
                                .background(
                                    Color(0xFF536DFE).copy(alpha = 0.28f),
                                    CircleShape
                                )
                        )
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .background(
                                color = if (isListening) Color(0xFFE53935) else Color(0xFF536DFE),
                                shape = CircleShape
                            )
                            .clickable { onToggleListening() }
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Start listening",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }
        }
    }
}