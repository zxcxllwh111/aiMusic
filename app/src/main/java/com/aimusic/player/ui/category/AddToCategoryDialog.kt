package com.aimusic.player.ui.category

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.ui.components.RoundIcon
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding

/**
 * 加入分类对话框：勾选多个分类（一歌可属多个分类）
 */
@Composable
fun AddToCategoryDialog(
    viewModel: CategoryViewModel,
    onConfirm: (categoryIds: List<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val selected = remember { mutableStateListOf<Long>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入分类", fontWeight = FontWeight.SemiBold) },
        text = {
            if (categories.isEmpty()) {
                Text("暂无分类，请先在首页「分类」里新建")
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(categories, key = { it.id }) { category ->
                        val checked = category.id in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selected -= category.id else selected += category.id
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) selected += category.id
                                    else selected -= category.id
                                },
                                colors = CheckboxDefaults.colors(checkedColor = NcmRed),
                            )
                            RoundIcon(
                                icon = Icons.Default.LibraryMusic,
                                size = 32,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(category.name, fontSize = 15.sp, color = TextPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selected.toList()) },
                enabled = selected.isNotEmpty(),
            ) { Text("确定", color = NcmRed, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
