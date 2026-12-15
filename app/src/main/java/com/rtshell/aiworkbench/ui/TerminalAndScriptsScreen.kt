package com.rtshell.aiworkbench.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

@Composable
fun TerminalAndScriptsScreen(
    viewModel: WorkbenchViewModel,
    onRequestOverlayPermission: () -> Unit
) {
    val subTab by viewModel.terminalSubTab.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WorkbenchColors.Surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("SH 脚本", "Root 终端", "文件").forEachIndexed { idx, label ->
                val selected = subTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) WorkbenchColors.EmeraldDim else WorkbenchColors.SurfaceElevated)
                        .border(
                            1.dp,
                            if (selected) WorkbenchColors.Emerald else WorkbenchColors.Border,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable {
                            if (idx == 2) viewModel.refreshCurrentDir()
                            viewModel.selectTerminalSubTab(idx)
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        when (subTab) {
            0 -> ScriptsTabContent(viewModel)
            1 -> TerminalScreen(viewModel, onRequestOverlayPermission)
            else -> FileManagerTabContent(viewModel)
        }
    }
}
