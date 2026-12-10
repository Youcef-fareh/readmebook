package org.readbookme.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.readbookme.app.data.storage.PlatformBridge
import org.readbookme.app.domain.model.AppBackgroundPreset
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.GroupBy
import org.readbookme.app.domain.model.ReadingStatus
import org.readbookme.app.domain.model.SortOrder
import org.readbookme.app.i18n.AppLanguage
import org.readbookme.app.state.ReadBookMeStateHolder
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: ReadBookMeStateHolder,
    onOpenWebCapture: () -> Unit,
    onOpenDictionaries: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val s = state.strings
    var showSortMenu by remember { mutableStateOf(false) }
    var showGroupMenu by remember { mutableStateOf(false) }
    var showNewShelfDialog by remember { mutableStateOf(false) }
    var editingBook by remember { mutableStateOf<Book?>(null) }

    val stats = state.readingStats()
    val resumeBook = state.books
        .filter { it.status == ReadingStatus.READING && it.progress < 1f }
        .maxByOrNull { it.lastReadAtEpochMs }

    val hasCustomBg = state.backgroundPreset != AppBackgroundPreset.DEFAULT &&
        (state.backgroundPreset != AppBackgroundPreset.CUSTOM_IMAGE || state.backgroundImageBitmap != null)

    Scaffold(
        containerColor = if (hasCustomBg) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = if (hasCustomBg) {
                    TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f))
                } else {
                    TopAppBarDefaults.topAppBarColors()
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "RB",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Column {
                            Text(s.appTitle, fontWeight = FontWeight.Bold)
                            Text(
                                text = state.capabilities.platformName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = state.language == lang,
                                onClick = { state.setAppLanguage(lang) },
                                label = { Text(lang.code.uppercase()) },
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        }
                        FilterChip(
                            selected = state.isNightMode,
                            onClick = { state.toggleNightMode() },
                            label = { Text(if (state.isNightMode) "🌙" else "☀") },
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        TextButton(onClick = { PlatformBridge.pickBookFiles { state.importFiles(it) } }) {
                            Text(s.importBooks)
                        }
                        if (state.capabilities.supportsFolderScan) {
                            TextButton(onClick = { PlatformBridge.scanFolderForBooks { state.importFiles(it) } }) {
                                Text(s.scanFolder)
                            }
                        }
                        TextButton(onClick = onOpenWebCapture) { Text(s.webCapture) }
                        TextButton(onClick = onOpenDictionaries) { Text(s.dictionaries) }
                        TextButton(onClick = onOpenBackup) { Text(s.backupRestore) }
                        TextButton(onClick = onOpenStats) { Text(s.stats) }
                        TextButton(onClick = onOpenSettings) { Text(s.settings) }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            state.statusMessage?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { state.statusMessage = null }) { Text(s.close) }
                }
                Spacer(Modifier.height(8.dp))
            }

            LibraryWelcomePanel(
                title = s.libraryWelcomeTitle,
                subtitle = s.libraryWelcomeSubtitle,
                continueReadingLabel = s.continueReading,
                importLabel = s.importBooks,
                resumeBook = resumeBook,
                onContinue = { resumeBook?.let { state.openBook(it.id) } },
                onImport = { PlatformBridge.pickBookFiles { state.importFiles(it) } }
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatPill(label = s.allBooks, value = stats.totalBooks.toString(), accent = Color(0xFF0E7C74))
                StatPill(label = s.readingNow, value = stats.booksReading.toString(), accent = Color(0xFFC77F1B))
                StatPill(label = s.finished, value = stats.booksFinished.toString(), accent = Color(0xFF3F9B63))
                StatPill(label = s.highlights, value = stats.totalHighlights.toString(), accent = Color(0xFF7A5FD0))
                StatPill(label = s.wordsRead, value = stats.estimatedWordsRead.toString(), accent = Color(0xFF3E7BD6))
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { state.searchQuery = it },
                    placeholder = { Text(s.searchPlaceholder) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )

                Box {
                    OutlinedButton(onClick = { showSortMenu = true }) {
                        Text("${s.sortBy}: ${state.sortOrder.name}")
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        SortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = { Text(order.name) },
                                onClick = {
                                    state.sortOrder = order
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }

                Box {
                    OutlinedButton(onClick = { showGroupMenu = true }) {
                        Text("${s.groupBy}: ${state.groupBy.name}")
                    }
                    DropdownMenu(expanded = showGroupMenu, onDismissRequest = { showGroupMenu = false }) {
                        GroupBy.entries.forEach { grp ->
                            DropdownMenuItem(
                                text = { Text(grp.name) },
                                onClick = {
                                    state.groupBy = grp
                                    showGroupMenu = false
                                }
                            )
                        }
                    }
                }

                FilterChip(
                    selected = state.isGridView,
                    onClick = { state.isGridView = !state.isGridView },
                    label = { Text(if (state.isGridView) s.grid else s.list) }
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                state.shelves.forEach { shelf ->
                    val label = when (shelf.id) {
                        "all" -> s.allBooks
                        "reading" -> s.readingNow
                        "finished" -> s.finished
                        "audiobooks" -> s.audiobooks
                        "podcasts" -> s.podcasts
                        else -> shelf.name
                    }
                    FilterChip(
                        selected = state.selectedShelfId == shelf.id,
                        onClick = { state.selectedShelfId = shelf.id },
                        label = { Text(label) }
                    )
                }
                AssistChip(
                    onClick = { showNewShelfDialog = true },
                    label = { Text("+ ${s.addShelf}") }
                )
            }

            Spacer(Modifier.height(12.dp))

            val grouped = state.groupedBooks()
            val totalCount = grouped.values.sumOf { it.size }
            if (totalCount == 0) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(s.noBooksMessage, style = MaterialTheme.typography.bodyLarge)
                }
            } else if (state.isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 240.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    grouped.forEach { (groupName, groupBooks) ->
                        if (groupName.isNotEmpty()) {
                            item(key = "hdr-$groupName", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "$groupName (${groupBooks.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                        items(groupBooks, key = { it.id }) { book ->
                            BookLibraryCard(
                                book = book,
                                openLabel = s.openBook,
                                parallelLabel = s.openParallel,
                                metadataLabel = s.editMetadata,
                                onOpen = { state.openBook(book.id) },
                                onOpenParallel = { state.openParallelBook(book.id) },
                                onEditMetadata = { editingBook = book },
                                removeLabel = s.remove,
                                onDelete = { state.deleteBook(book.id) },
                                isGridView = true
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    grouped.forEach { (groupName, groupBooks) ->
                        if (groupName.isNotEmpty()) {
                            item(key = "hdr-$groupName") {
                                Text(
                                    text = "$groupName (${groupBooks.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                        items(groupBooks, key = { it.id }) { book ->
                            BookLibraryCard(
                                book = book,
                                openLabel = s.openBook,
                                parallelLabel = s.openParallel,
                                metadataLabel = s.editMetadata,
                                onOpen = { state.openBook(book.id) },
                                onOpenParallel = { state.openParallelBook(book.id) },
                                onEditMetadata = { editingBook = book },
                                removeLabel = s.remove,
                                onDelete = { state.deleteBook(book.id) },
                                isGridView = false
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewShelfDialog) {
        var shelfName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewShelfDialog = false },
            title = { Text(s.addShelf) },
            text = {
                OutlinedTextField(
                    value = shelfName,
                    onValueChange = { shelfName = it },
                    label = { Text(s.customShelves) },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    enabled = shelfName.isNotBlank(),
                    onClick = {
                    state.createCustomShelf(shelfName)
                    showNewShelfDialog = false
                    }
                ) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { showNewShelfDialog = false }) { Text(s.cancel) }
            }
        )
    }

    editingBook?.let { target ->
        MetadataEditorDialog(
            book = target,
            state = state,
            onDismiss = { editingBook = null }
        )
    }
}

@Composable
private fun LibraryWelcomePanel(
    title: String,
    subtitle: String,
    continueReadingLabel: String,
    importLabel: String,
    resumeBook: Book?,
    onContinue: () -> Unit,
    onImport: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF0B3D3C), Color(0xFF14726A))))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
            .padding(horizontal = 22.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                text = if (resumeBook != null) continueReadingLabel else "✦ ReadBookMe",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFF0B45C)
            )
            Text(
                text = resumeBook?.title ?: title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFF2ECDC),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = resumeBook?.let { "${it.author} · ${it.format.displayName}" } ?: subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFC9D6CB),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (resumeBook != null) {
                LinearProgressIndicator(
                    progress = { resumeBook.progress.coerceIn(0f, 1f) },
                    color = Color(0xFFF0B45C),
                    trackColor = Color.White.copy(alpha = 0.20f),
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                )
                Button(onClick = onContinue) { Text(continueReadingLabel) }
            } else {
                Button(onClick = onImport) { Text(importLabel) }
            }
        }
        if (resumeBook != null) {
            BookCoverArt(
                book = resumeBook,
                modifier = Modifier.width(72.dp).height(104.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("RB", color = Color(0xFFF0B45C), fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BookCoverArt(
    book: Book,
    modifier: Modifier = Modifier.width(68.dp).height(98.dp)
) {
    val coverBitmap = remember(book.id, book.coverImageBytes) {
        book.coverImageBytes?.let { PlatformBridge.decodeImageBitmap(it) }
    }
    val palettes = listOf(
        Color(0xFF4A3B8F) to Color(0xFF7B61FF),
        Color(0xFF1E5F74) to Color(0xFF3E92CC),
        Color(0xFF8C4A27) to Color(0xFFD9822B),
        Color(0xFF2E6F40) to Color(0xFF5FAD56),
        Color(0xFF7A2848) to Color(0xFFC85A7C)
    )
    val (c1, c2) = palettes[abs(book.id.hashCode()) % palettes.size]
    val initials = book.title
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifBlank { "BK" }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.verticalGradient(listOf(c1, c2)))
    ) {
        if (coverBitmap != null) {
            Image(
                bitmap = coverBitmap,
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        Text(
            text = book.format.displayName,
            color = Color.White.copy(alpha = 0.95f),
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun BookLibraryCard(
    book: Book,
    openLabel: String,
    parallelLabel: String,
    metadataLabel: String,
    removeLabel: String,
    onOpen: () -> Unit,
    onOpenParallel: () -> Unit,
    onEditMetadata: () -> Unit,
    onDelete: () -> Unit,
    isGridView: Boolean
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() },
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            if (isGridView) {
                BookCoverArt(book, modifier = Modifier.fillMaxWidth().height(220.dp))
                BookCardDetails(book, Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
            } else {
                Row(
                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    BookCoverArt(book)
                    BookCardDetails(book, Modifier.weight(1f))
                }
            }

            LinearProgressIndicator(
                progress = { book.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${(book.progress * 100).toInt()}% • ${book.status.name}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f).padding(start = 14.dp)
                )
                Button(onClick = onOpen, modifier = Modifier.padding(end = 10.dp)) { Text(openLabel) }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!book.isSample) {
                    TextButton(onClick = onDelete) { Text(removeLabel) }
                }
                TextButton(onClick = onEditMetadata) { Text(metadataLabel) }
                OutlinedButton(onClick = onOpenParallel) { Text(parallelLabel) }
            }
        }
    }
}

@Composable
private fun BookCardDetails(book: Book, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = book.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = book.author,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (book.description.isNotBlank()) {
            Text(
                text = book.description,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MetadataEditorDialog(
    book: Book,
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val s = state.strings
    var title by remember { mutableStateOf(book.title) }
    var author by remember { mutableStateOf(book.author) }
    var description by remember { mutableStateOf(book.description) }
    var isbn by remember { mutableStateOf(book.isbn) }
    var candidates by remember { mutableStateOf(emptyList<org.readbookme.app.domain.model.MetadataCandidate>()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.editMetadata}: ${book.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") })
                OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text("Author") })
                OutlinedTextField(value = isbn, onValueChange = { isbn = it }, label = { Text("ISBN") })
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Description") })

                Text("Status", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReadingStatus.entries.forEach { st ->
                        FilterChip(
                            selected = book.status == st,
                            onClick = { state.setBookStatus(book.id, st) },
                            label = { Text(st.name) }
                        )
                    }
                }

                OutlinedButton(onClick = { candidates = state.lookupMetadataCandidates(title) }) {
                    Text("Lookup Metadata (Open Library / Google Books)")
                }
                candidates.forEach { c ->
                    TextButton(onClick = {
                        title = c.title
                        author = c.author
                        description = c.description
                        isbn = c.isbn
                    }) {
                        Text("${c.source}: ${c.title} (${c.isbn})")
                    }
                }
                val customShelves = state.shelves.filter { !it.isSystem }
                if (customShelves.isNotEmpty()) {
                    Text(s.customShelves, style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        customShelves.forEach { shelf ->
                            FilterChip(
                                selected = shelf.id in book.shelfIds,
                                onClick = { state.assignBookToShelf(book.id, shelf.id) },
                                label = { Text(shelf.name) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                state.updateBookMetadata(book.id, title, author, description, isbn)
                onDismiss()
            }) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        }
    )
}
