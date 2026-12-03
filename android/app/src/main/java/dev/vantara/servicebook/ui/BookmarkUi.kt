package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vantara.servicebook.data.Bookmark

/**
 * Star button for a document or system. Filled when bookmarked. Tapping opens a small
 * dialog to add an optional note (or edit it, or remove the bookmark).
 */
@Composable
fun BookmarkButton(ldp: String, key: String, kind: String, ref: String, title: String?, detail: String = "") {
    val all by app.bookmarks.all.collectAsState()
    val existing = app.bookmarks.find(ldp, key, kind, ref, all)
    var editing by remember { mutableStateOf(false) }
    val what = if (kind == Bookmark.SYSTEM) "system" else "document"
    IconButton(onClick = { editing = true }, enabled = title != null) {
        if (existing != null) Icon(Icons.Filled.Star, "Bookmarked – edit or remove", tint = MaterialTheme.colorScheme.primary)
        else Icon(Icons.Outlined.StarBorder, "Bookmark this $what")
    }
    if (editing && title != null) {
        BookmarkDialog(
            heading = if (existing != null) "Bookmark" else "Bookmark this $what",
            title = existing?.title ?: title,
            note = existing?.note ?: "",
            isNew = existing == null,
            onSave = { note ->
                app.bookmarks.put(Bookmark(ldp = ldp, variantKey = key, kind = kind, ref = ref, title = title, detail = detail, note = note.trim()))
                editing = false
            },
            onRemove = { existing?.let { app.bookmarks.delete(it.id) }; editing = false },
            onDismiss = { editing = false },
        )
    }
}

@Composable
fun BookmarkDialog(heading: String, title: String, note: String, isNew: Boolean, onSave: (String) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = {
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 12.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(500) },
                    label = { Text("Note (optional)") },
                    placeholder = { Text("e.g. Torque 25 Nm, done March 2027") },
                    minLines = 2, maxLines = 5,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(if (isNew) "Bookmark" else "Save") } },
        dismissButton = {
            if (isNew) TextButton(onClick = onDismiss) { Text("Cancel") }
            else TextButton(onClick = onRemove) { Text("Remove bookmark", color = MaterialTheme.colorScheme.error) }
        },
    )
}

/** "Bookmarks" section at the top of a car's page: tap to open, pencil to edit the note or remove. */
fun LazyListScope.bookmarkSection(marks: List<Bookmark>, onOpen: (Bookmark) -> Unit, onEdit: (Bookmark) -> Unit) {
    if (marks.isEmpty()) return
    item(key = "bm-head") {
        Text("Bookmarks", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
    }
    itemsIndexed(marks, key = { i, b -> "bm:$i:${b.id}" }) { _, b ->
        ListItem(
            leadingContent = {
                Icon(if (b.kind == Bookmark.SYSTEM) Icons.Outlined.FolderOpen else Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Column {
                    if (b.detail.isNotBlank()) Text(b.detail, style = MaterialTheme.typography.bodySmall)
                    if (b.note.isNotBlank()) Text(b.note, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            },
            trailingContent = { IconButton(onClick = { onEdit(b) }) { Icon(Icons.Filled.Edit, "Edit note or remove") } },
            modifier = Modifier.clickable { onOpen(b) },
        )
        HorizontalDivider()
    }
}
