package com.mindtype.ai.keyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindtype.ai.keyboard.ai.GroqApiKeyManager

@Composable
fun TranslateDrawerLayout(
    hasApiKey: Boolean,
    selectedLanguage: String,
    sourceTextPreview: String,
    translatedResult: String,
    isTranslating: Boolean,
    statusMessage: String?,
    onLanguageSelected: (String) -> Unit,
    onTranslateClick: (String) -> Unit,
    onReplaceWithTranslation: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onBackToQwerty: () -> Unit
) {
    var customLanguage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp)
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

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Translate,
                    contentDescription = null,
                    tint = Color(0xFF536DFE),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Translate → $selectedLanguage",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Key,
                    contentDescription = "API Key Settings",
                    tint = if (hasApiKey) Color(0xFF536DFE) else Color(0xFFFF5252),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (!hasApiKey) {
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
                    Text("Groq API Key Required", color = Color.White, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Add your Groq API key in MindType Settings to translate text.",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onOpenSettings,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF536DFE))
                    ) {
                        Text("Open Settings", color = Color.White, fontSize = 13.sp)
                    }
                }
            }
        } else {
            // Target Language Selector Chips
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(GroqApiKeyManager.SUPPORTED_LANGUAGES) { lang ->
                    val isSelected = selectedLanguage.equals(lang, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) Color(0xFF536DFE) else Color(0xFF232B3E),
                        modifier = Modifier.clickable {
                            onLanguageSelected(lang)
                            onTranslateClick(lang)
                        }
                    ) {
                        Text(
                            text = lang,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Source & Translation Result Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF1E1E24),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    if (translatedResult.isNotEmpty()) {
                        Text(
                            text = translatedResult,
                            color = Color.White,
                            fontSize = 14.sp
                        )
                    } else if (isTranslating) {
                        Text(
                            text = "Translating to $selectedLanguage...",
                            color = Color(0xFF8C9EFF),
                            fontSize = 13.sp
                        )
                    } else {
                        Text(
                            text = if (sourceTextPreview.isBlank()) {
                                "Type or select text in the app first, then tap Translate."
                            } else {
                                "Text to translate: \"$sourceTextPreview\""
                            },
                            color = Color.Gray,
                            fontSize = 12.sp,
                            maxLines = 3
                        )
                    }

                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage,
                            color = Color(0xFFFF8A80),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Bottom Action Row: Custom Language + Translate / Replace Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .background(Color(0xFF1E1E24), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = customLanguage,
                        onValueChange = { customLanguage = it },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = Color.White,
                            fontSize = 12.sp
                        ),
                        decorationBox = { innerTextField ->
                            if (customLanguage.isEmpty()) {
                                Text(
                                    text = "Other language (e.g. Bengali)...",
                                    color = Color.Gray,
                                    fontSize = 12.sp
                                )
                            }
                            innerTextField()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Button(
                    enabled = !isTranslating,
                    onClick = {
                        val target = customLanguage.trim().ifEmpty { selectedLanguage }
                        if (customLanguage.isNotBlank()) {
                            onLanguageSelected(target)
                            customLanguage = ""
                        }
                        onTranslateClick(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C3180)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Text(
                        text = if (isTranslating) "..." else "Translate",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                }

                if (translatedResult.isNotEmpty()) {
                    Button(
                        onClick = { onReplaceWithTranslation(translatedResult) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF536DFE)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Apply",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Replace", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}