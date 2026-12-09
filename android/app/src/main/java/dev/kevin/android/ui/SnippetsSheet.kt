package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.ui.theme.KevinColors

data class PromptSnippetItem(
    val id: String,
    val title: String,
    val body: String,
    val category: String = "General",
)

@Composable
fun SnippetsSheetDialog(
    snippets: List<PromptSnippetItem>,
    onInsert: (String) -> Unit,
    onSaveSnippet: (id: String?, title: String, body: String, category: String) -> Unit,
    onDeleteSnippet: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var isEditorOpen by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var draftTitle by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("General") }
    var draftBody by remember { mutableStateOf("") }

    fun openNewEditor() {
        editingId = null
        draftTitle = ""
        draftCategory = "General"
        draftBody = ""
        isEditorOpen = true
    }

    fun openEditEditor(snippet: PromptSnippetItem) {
        editingId = snippet.id
        draftTitle = snippet.title
        draftCategory = snippet.category.ifBlank { "General" }
        draftBody = snippet.body
        isEditorOpen = true
    }

    fun closeEditor() {
        isEditorOpen = false
        editingId = null
        draftTitle = ""
        draftCategory = "General"
        draftBody = ""
    }

    val filteredSnippets = remember(snippets, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            snippets
        } else {
            snippets.filter { item ->
                item.title.lowercase().contains(q) ||
                    item.category.lowercase().contains(q) ||
                    item.body.lowercase().contains(q)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = KevinColors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Default.BookmarkBorder,
                            contentDescription = null,
                            tint = KevinColors.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Saved Snippets",
                            style = MaterialTheme.typography.titleMedium,
                            color = KevinColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!isEditorOpen) {
                            TextButton(
                                onClick = { openNewEditor() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = KevinColors.Accent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "New",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = KevinColors.Accent,
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = KevinColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Quick search filter when > 3 snippets
                if (snippets.size > 3) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = "Filter snippets…",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextMuted,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = KevinColors.TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear filter",
                                        tint = KevinColors.TextSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        colors = snippetTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // Inline Add/Edit editor card
                if (isEditorOpen) {
                    SnippetEditorCard(
                        isEditing = editingId != null,
                        title = draftTitle,
                        onTitleChange = { draftTitle = it },
                        category = draftCategory,
                        onCategoryChange = { draftCategory = it },
                        body = draftBody,
                        onBodyChange = { draftBody = it },
                        onCancel = { closeEditor() },
                        onSave = {
                            val cleanTitle = draftTitle.trim()
                            val cleanBody = draftBody.trim()
                            val cleanCategory = draftCategory.trim().ifBlank { "General" }
                            if (cleanTitle.isNotEmpty() && cleanBody.isNotEmpty()) {
                                onSaveSnippet(editingId, cleanTitle, cleanBody, cleanCategory)
                                closeEditor()
                            }
                        },
                    )
                }

                HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.6f))

                // Scrollable list of snippet cards
                if (filteredSnippets.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (snippets.isEmpty()) {
                                "No saved snippets yet"
                            } else {
                                "No snippets match \"$searchQuery\""
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = KevinColors.TextPrimary,
                        )
                        Text(
                            text = if (snippets.isEmpty()) {
                                "Save reusable prompts for code reviews, tests, or follow-ups."
                            } else {
                                "Try another keyword or create a new snippet."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                        )
                        if (snippets.isEmpty() && !isEditorOpen) {
                            OutlinedButton(
                                onClick = { openNewEditor() },
                                border = BorderStroke(1.dp, KevinColors.Accent.copy(alpha = 0.7f)),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = KevinColors.Accent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Add Snippet", color = KevinColors.Accent)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filteredSnippets, key = { it.id }) { snippet ->
                            SnippetRowCard(
                                snippet = snippet,
                                onTap = {
                                    onInsert(snippet.body)
                                    onDismiss()
                                },
                                onEdit = { openEditEditor(snippet) },
                                onDelete = {
                                    if (editingId == snippet.id) {
                                        closeEditor()
                                    }
                                    onDeleteSnippet(snippet.id)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnippetEditorCard(
    isEditing: Boolean,
    title: String,
    onTitleChange: (String) -> Unit,
    category: String,
    onCategoryChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val canSave = title.isNotBlank() && body.isNotBlank()

    Card(
        colors = CardDefaults.cardColors(containerColor = KevinColors.SurfaceElevated),
        border = BorderStroke(1.dp, KevinColors.Accent.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isEditing) "Edit Snippet" else "New Snippet",
                style = MaterialTheme.typography.titleSmall,
                color = KevinColors.TextPrimary,
            )

            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text("Title") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = snippetTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = category,
                onValueChange = onCategoryChange,
                label = { Text("Category") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                colors = snippetTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = body,
                onValueChange = onBodyChange,
                label = { Text("Prompt text") },
                minLines = 3,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = snippetTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) {
                    Text("Cancel", color = KevinColors.TextSecondary)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onSave,
                    enabled = canSave,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KevinColors.Accent,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text("Save", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun SnippetRowCard(
    snippet: PromptSnippetItem,
    onTap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = KevinColors.SurfaceElevated),
        border = BorderStroke(1.dp, KevinColors.Border),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onTap),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = snippet.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = KevinColors.SurfaceHighlight,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = snippet.category.ifBlank { "General" },
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit snippet",
                        tint = KevinColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete snippet",
                        tint = KevinColors.StatusError.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Text(
                text = snippet.body,
                style = MaterialTheme.typography.bodySmall,
                color = KevinColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun snippetTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = KevinColors.Accent,
    unfocusedBorderColor = KevinColors.Border,
    focusedContainerColor = KevinColors.Background,
    unfocusedContainerColor = KevinColors.Background,
    focusedTextColor = KevinColors.TextPrimary,
    unfocusedTextColor = KevinColors.TextPrimary,
    focusedLabelColor = KevinColors.Accent,
    unfocusedLabelColor = KevinColors.TextMuted,
    cursorColor = KevinColors.Accent,
)
