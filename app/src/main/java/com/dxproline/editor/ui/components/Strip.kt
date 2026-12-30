package com.dxproline.editor.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import com.dxproline.editor.ui.theme.*

@Composable
fun Strip(color: Color = Panel, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().background(color).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
fun Action(label: String, color: Color = Ink, click: () -> Unit) {
    Box(Modifier.heightIn(min = 36.dp).clickable(onClick = click)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, color = color, fontSize = 13.sp, maxLines = 1)
    }
}
