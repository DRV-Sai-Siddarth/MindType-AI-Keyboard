package com.mindtype.ai.keyboard.suggestions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SuggestionBar(
    candidates: List<CandidateItem>,
    onCandidateSelected: (CandidateItem) -> Unit,
    modifier: Modifier = Modifier
) {
    // Fixed height container prevents UI layout jumps when empty
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(Color(0xFF1B1C1E)),
        contentAlignment = Alignment.CenterStart
    ) {
        if (candidates.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(candidates) { candidate ->
                    val chipColor = when (candidate.type) {
                        SuggestionType.EMOJI -> Color(0xFF2C2D30)
                        SuggestionType.NEXT_WORD_PREDICTION -> Color(0xFF3B4861)
                        SuggestionType.WORD_COMPLETION -> Color(0xFF28354A)
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = chipColor,
                        modifier = Modifier.clickable { onCandidateSelected(candidate) }
                    ) {
                        Text(
                            text = candidate.text,
                            color = Color.White,
                            fontSize = if (candidate.type == SuggestionType.EMOJI) 18.sp else 14.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}