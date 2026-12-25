package com.eeaao.app.ui.screens.planner

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.NoteItem
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

@Composable
fun NotesTabContent(
    container: AppContainer,
    isLocalMode: Boolean,
    notes: List<NoteItem>,
    onTogglePin: (NoteItem) -> Unit,
    onEditNote: (NoteItem) -> Unit,
    onDuplicateNote: (NoteItem) -> Unit,
    onDeleteNote: (String) -> Unit,
    onAddNoteClick: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var query by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var gridMode by remember { mutableStateOf(false) }
    var serverResults by remember { mutableStateOf<List<NoteItem>?>(null) }

    val allTags = remember(notes) {
        notes.flatMap { it.tags.split(",") }.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(15)
    }
    val visibleNotes = remember(notes, serverResults, query, selectedTag) {
        val base = serverResults ?: notes
        base.filter { n ->
            val tagOk = selectedTag == null || n.tags.split(",").map { it.trim() }.contains(selectedTag)
            val qOk = query.isBlank() || serverResults != null ||
                "${n.title} ${n.body} ${n.tags}".contains(query, ignoreCase = true)
            tagOk && qOk
        }
    }
    val pinnedNotes = visibleNotes.filter { it.pinned }
    val otherNotes = visibleNotes.filter { !it.pinned }

    val shareNote: (NoteItem) -> Unit = { n ->
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, n.title)
            putExtra(Intent.EXTRA_TEXT, "${n.title}\n\n${n.body}")
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Bagikan catatan")) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text(if (isLocalMode) "Catatan" else "Catatan & FTS5", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("${notes.size} catatan · ${pinnedNotes.size} disematkan", fontSize = 11.5.sp, color = p.textMuted)
                    }
                    Row {
                        IconButton(onClick = { gridMode = !gridMode }, modifier = Modifier.size(34.dp)) {
                            Icon(if (gridMode) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView, "Ubah tampilan", tint = p.accent)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedSoftField(query, { query = it; if (it.isBlank()) serverResults = null }, "Cari judul, isi, atau tag...", Modifier.weight(1f))
                    Button(
                        onClick = {
                            if (!isLocalMode && query.isNotBlank()) {
                                scope.launch { serverResults = runCatching { container.api.searchNotes(query) }.getOrNull() }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(54.dp)
                    ) { Text("Cari") }
                }
                if (allTags.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(selected = selectedTag == null, onClick = { selectedTag = null }, label = { Text("Semua") }) }
                        items(allTags) { tag ->
                            FilterChip(
                                selected = selectedTag == tag,
                                onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                label = { Text("#$tag", fontSize = 11.5.sp) }
                            )
                        }
                    }
                }
            }
        }

        if (visibleNotes.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Description, null, tint = p.textSoft, modifier = Modifier.size(36.dp))
                        Text("Tidak ada catatan", fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddNoteClick, shape = RoundedCornerShape(12.dp)) { Text("Tulis Catatan Baru") }
                    }
                }
            }
        } else {
            if (pinnedNotes.isNotEmpty()) {
                item { Text("Disematkan", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = p.textMuted, modifier = Modifier.padding(start = 4.dp)) }
                if (gridMode) {
                    items(pinnedNotes.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { n ->
                                NoteCardItem(n, true, Modifier.weight(1f), { onEditNote(n) }, { onTogglePin(n) }, { clipboard.setText(AnnotatedString("${n.title}\n\n${n.body}")); onNotify("Disalin") }, { shareNote(n) }, { onDuplicateNote(n) }, { onDeleteNote(n.id) })
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(pinnedNotes, key = { "pin-${it.id}" }) { n ->
                        NoteCardItem(n, false, Modifier.fillMaxWidth(), { onEditNote(n) }, { onTogglePin(n) }, { clipboard.setText(AnnotatedString("${n.title}\n\n${n.body}")); onNotify("Disalin") }, { shareNote(n) }, { onDuplicateNote(n) }, { onDeleteNote(n.id) })
                    }
                }
            }
            if (otherNotes.isNotEmpty()) {
                if (pinnedNotes.isNotEmpty()) {
                    item { Text("Catatan Lainnya", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = p.textMuted, modifier = Modifier.padding(start = 4.dp)) }
                }
                if (gridMode) {
                    items(otherNotes.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { n ->
                                NoteCardItem(n, true, Modifier.weight(1f), { onEditNote(n) }, { onTogglePin(n) }, { clipboard.setText(AnnotatedString("${n.title}\n\n${n.body}")); onNotify("Disalin") }, { shareNote(n) }, { onDuplicateNote(n) }, { onDeleteNote(n.id) })
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(otherNotes, key = { it.id }) { n ->
                        NoteCardItem(n, false, Modifier.fillMaxWidth(), { onEditNote(n) }, { onTogglePin(n) }, { clipboard.setText(AnnotatedString("${n.title}\n\n${n.body}")); onNotify("Disalin") }, { shareNote(n) }, { onDuplicateNote(n) }, { onDeleteNote(n.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteCardItem(
    n: NoteItem,
    compact: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = EeaaoColors.current
    val words = remember(n.body) { n.body.trim().split(Regex("\\s+")).count { it.isNotBlank() } }
    SoftCard(padding = if (compact) 12.dp else 15.dp, modifier = modifier.clickable(onClick = onOpen)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(n.title, fontSize = if (compact) 13.5.sp else 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = onPin, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Outlined.PushPin, "Pin", tint = if (n.pinned) p.accent else p.textSoft, modifier = Modifier.size(16.dp))
            }
        }
        if (n.body.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(n.body, fontSize = 12.5.sp, color = p.textMuted, maxLines = if (compact) 5 else 4, overflow = TextOverflow.Ellipsis)
        }
        if (n.tags.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                n.tags.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(if (compact) 2 else 4).forEach {
                    StatusPill("#$it", PillTone.Info)
                }
            }
        }
        if (!compact) {
            Spacer(Modifier.height(8.dp))
            HairlineDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$words kata", fontSize = 11.sp, color = p.textSoft)
                Row {
                    IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.ContentCopy, "Salin", tint = p.textMuted, modifier = Modifier.size(15.dp)) }
                    IconButton(onClick = onShare, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Share, "Bagikan", tint = p.textMuted, modifier = Modifier.size(15.dp)) }
                    IconButton(onClick = onDuplicate, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.LibraryAdd, "Duplikat", tint = p.textMuted, modifier = Modifier.size(15.dp)) }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err, modifier = Modifier.size(16.dp)) }
                }
            }
        }
    }
}
