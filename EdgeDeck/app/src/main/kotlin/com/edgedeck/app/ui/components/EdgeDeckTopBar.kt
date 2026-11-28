package com.edgedeck.app.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.edgedeck.app.ui.theme.Carbon

/** Transparent top bar over the carbon background; handles status-bar insets itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EdgeDeckTopBar(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    navigationIcon: @Composable () -> Unit = {},
) {
    TopAppBar(
        title = { Text(text = title, style = MaterialTheme.typography.titleLarge) },
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Carbon.NearBlack,
            titleContentColor = Carbon.White,
            navigationIconContentColor = Carbon.White,
            actionIconContentColor = Carbon.White,
        ),
    )
}
