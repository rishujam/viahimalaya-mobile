package com.via.himalaya.ui.components

import android.view.Gravity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

private val SheetShape = RoundedCornerShape(14.dp)

/**
 * The question on a tap on a path to a road head, as an action sheet at the
 * bottom of the screen: a card with "Use this route as" and the two choices stacked,
 * then Cancel on its own card below. A choice is left out when it does not apply
 * (start is not offered past the goal). A tap outside or Back cancels.
 */
@Composable
fun TrailheadSheet(
    canStart: Boolean,
    canFinish: Boolean,
    onStart: () -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setGravity(Gravity.BOTTOM) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(shape = SheetShape, color = MaterialTheme.colorScheme.surface) {
                Column {
                    Text(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        text = "Use this route as",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (canStart) {
                        HorizontalDivider()
                        SheetAction("Start route", MaterialTheme.colorScheme.primary, onClick = onStart)
                    }
                    if (canFinish) {
                        HorizontalDivider()
                        SheetAction("End route", MaterialTheme.colorScheme.tertiary, onClick = onFinish)
                    }
                }
            }
            Surface(shape = SheetShape, color = MaterialTheme.colorScheme.surface) {
                SheetAction(
                    "Cancel",
                    MaterialTheme.colorScheme.error,
                    bold = true,
                    onClick = onCancel
                )
            }
        }
    }
}

@Composable
private fun SheetAction(label: String, color: Color, bold: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 18.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            color = color
        )
    }
}
