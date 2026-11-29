package com.mindtype.ai.keyboard.suggestions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SuggestionBar(
    candidates: List<CandidateItem>,
    onCandidateSelected: (CandidateItem) -> Unit,
    containerColor: Color = Color(0xFF000000),
    chipColor: Color = Color(0xFF1E1E24),
    textColor: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(containerColor)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (candidates.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Type to see word & emoji suggestions",
                    color = textColor.copy(alpha = 0.5f),
                    fontSize = 11.sp
                )
            }
        } else {
            LazyRow(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = candidates,
                    key = { candidate -> candidate.type.ordinal * 1_000_003 + candidate.text.hashCode() }
                ) { candidate ->
                    CandidateChip(
                        candidate = candidate,
                        chipColor = chipColor,
                        textColor = textColor,
                        onClick = { onCandidateSelected(candidate) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CandidateChip(
    candidate: CandidateItem,
    chipColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    val isEmoji = candidate.type == SuggestionType.EMOJI

    Box(
        modifier = Modifier
            .height(30.dp)
            .background(chipColor, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = if (isEmoji) 10.dp else 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = candidate.text,
            color = textColor,
            fontSize = if (isEmoji) 17.sp else 13.sp,
            fontWeight = if (candidate.type == SuggestionType.WORD_COMPLETION) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            }
        )
    }
}