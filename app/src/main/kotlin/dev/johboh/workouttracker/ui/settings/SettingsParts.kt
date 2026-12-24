package dev.johboh.workouttracker.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow

// The pieces the settings and their pages are made of: groups of rows, each row a title with a
// line under it, and a switch, buttons or an arrow at its end.

/** A settings screen: the title, Back, and [content] scrolling under it. [messages] show as a snackbar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScaffold(title: String, onBack: () -> Unit, messages: Flow<String>, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(messages) { messages.collect { snackbar.showSnackbar(it) } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag(tag),
            content = content,
        )
    }
}

/** Rows that belong together, on a card, under their name. */
@Composable
fun SettingsGroup(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
        )
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(top = if (title == null) 16.dp else 0.dp),
    ) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

/** The shape every row has. [textTag] is on the line under the title. */
@Composable
private fun SettingsRow(
    title: String,
    text: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    error: Boolean = false,
    textTag: String? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (textTag != null) Modifier.testTag(textTag) else Modifier,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = end)
    }
}

/** A row that opens something; [opensPage] adds the arrow of one with a page of its own. */
@Composable
fun SettingsLink(
    title: String,
    text: String?,
    tag: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    error: Boolean = false,
    opensPage: Boolean = true,
) = SettingsRow(title, text, Modifier.clickable(onClick = onClick).testTag(tag), icon, error) {
    if (opensPage) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** On or off, by a tap anywhere on the row. [nested]: only there while the one above it is on. */
@Composable
fun SettingsSwitch(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit, tag: String, nested: Boolean = false) = SettingsRow(
    title,
    text,
    Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange).testTag(tag).padding(start = if (nested) 16.dp else 0.dp),
) { Switch(checked = checked, onCheckedChange = null) }

/** A value with buttons to change it ([buttons]). */
@Composable
fun SettingsValue(title: String, text: String, textTag: String, buttons: @Composable RowScope.() -> Unit) =
    SettingsRow(title, text, textTag = textTag, end = buttons)

/** Text in a group that is not a row of its own. */
@Composable
fun SettingsNote(text: String, modifier: Modifier = Modifier, error: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)
