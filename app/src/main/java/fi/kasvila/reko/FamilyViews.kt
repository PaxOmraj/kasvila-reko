package fi.kasvila.reko

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * v61: "Tuoteperheet" — create, name, fill, reorder and delete product
 * families on the phone. The same families come from and go back to the
 * desktop in the sync, so they are kept in one place for both programs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamiliesView(
    state: AppState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (ProductFamily) -> Unit,
    /** Families whose order or content changed; the caller stamps and saves. */
    onSaveMany: (List<ProductFamily>) -> Unit
) {
    val fams = state.activeFamilies()
    val products = state.products.associateBy { it.id }
    val suggestions = remember(state.families, state.products) { Families.suggest(state) }
    var confirmSuggest by remember { mutableStateOf(false) }

    fun move(i: Int, d: Int) {
        val j = i + d
        if (j !in fams.indices) return
        val list = fams.toMutableList()
        val t = list[i]; list[i] = list[j]; list[j] = t
        // Renumber everything so the order is explicit on both devices.
        val changed = list.mapIndexedNotNull { k, f -> if (f.sort != k + 1) f.copy(sort = k + 1) else null }
        onSaveMany(changed)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tuoteperheet") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Takaisin") }
                },
                actions = {
                    IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Uusi tuoteperhe") }
                }
            )
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item {
                Text(
                    "Tuoteperheillä tilaukseen poimitaan tuotteet lyhyestä listasta: esim. FavaDuja → " +
                        "Mieto, Tulinen, Extra Tulinen. Perheet ovat samat kuin työpöytäohjelman " +
                        "tarjouksessa ja hinnastossa, ja muutokset kulkevat synkronoinnissa kumpaankin " +
                        "suuntaan. Sama tuote voi olla useassa perheessä.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row {
                    Button(onClick = onAdd) {
                        Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Uusi perhe")
                    }
                    Spacer(Modifier.width(8.dp))
                    if (suggestions.isNotEmpty()) {
                        OutlinedButton(onClick = { confirmSuggest = true }) {
                            Text("Ehdota perheitä (${suggestions.size})")
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (fams.isEmpty()) {
                    Text("Ei tuoteperheitä vielä.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            itemsIndexed(fams) { i, f ->
                val members = f.pids.mapNotNull { products[it] }.filter { !it.deleted }
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onEdit(f) }
                ) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name.ifBlank { "(nimetön)" }, fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (members.isEmpty()) "Ei tuotteita"
                                else "${members.size} tuotetta: " +
                                    members.take(4).joinToString(", ") { Families.labelFor(it, f) } +
                                    if (members.size > 4) " …" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { move(i, -1) }, enabled = i > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, "Siirrä ylös")
                        }
                        IconButton(onClick = { move(i, 1) }, enabled = i < fams.size - 1) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Siirrä alas")
                        }
                    }
                }
            }
        }
    }

    if (confirmSuggest) {
        AlertDialog(
            onDismissRequest = { confirmSuggest = false },
            title = { Text("Ehdotetut perheet") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Tuotteet, joiden nimi alkaa samalla sanalla ja jotka eivät ole vielä missään " +
                            "perheessä. Voit muokata ja poistaa perheitä luomisen jälkeen.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    suggestions.forEach { (name, pids) ->
                        Text("• $name (${pids.size} tuotetta)")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSuggest = false
                    val start = (state.activeFamilies().maxOfOrNull { it.sort } ?: 0) + 1
                    onSaveMany(suggestions.mapIndexed { k, (name, pids) ->
                        ProductFamily(id = Reko.newFamilyId(), name = name, pids = pids, sort = start + k)
                    })
                }) { Text("Luo kaikki") }
            },
            dismissButton = { TextButton(onClick = { confirmSuggest = false }) { Text("Peruuta") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyEditView(
    state: AppState,
    initial: ProductFamily?,
    onBack: () -> Unit,
    onSave: (ProductFamily) -> Unit,
    onDelete: (ProductFamily) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    val pids = remember { mutableStateListOf<String>().apply { initial?.pids?.let { addAll(it.distinct()) } } }
    val labels = remember { mutableStateMapOf<String, String>().apply { initial?.labels?.let { putAll(it) } } }
    var showAdd by remember { mutableStateOf(false) }
    var labelFor by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val byId = state.products.associateBy { it.id }
    val draft = ProductFamily(id = initial?.id ?: "", name = name, pids = pids.toList(), labels = labels.toMap())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (initial == null) "Uusi tuoteperhe" else "Muokkaa tuoteperhettä") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Takaisin") }
                },
                actions = {
                    if (initial != null) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, "Poista perhe", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                name, { name = it }, label = { Text("Perheen nimi (esim. FavaDuja)") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            Text("Tuotteet (${pids.size})", fontWeight = FontWeight.Bold)
            Text(
                "Järjestys on sama tilauksen valinnassa ja työpöydän hinnastossa. Lyhyt nimi " +
                    "(kynä) näkyy perheen sisällä; tyhjä = tuotteen nimi ilman perheen nimeä.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            pids.toList().forEachIndexed { i, pid ->
                val p = byId[pid]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (p != null) Families.labelFor(p, draft) else "(tuntematon tuote $pid)",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        val sub = buildList {
                            if (p != null) add(p.name)
                            if (p != null && (p.deleted || !p.active)) add("ei käytössä")
                        }
                        if (sub.isNotEmpty()) {
                            Text(sub.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = { labelFor = pid }) { Icon(Icons.Filled.Edit, "Lyhyt nimi") }
                    IconButton(onClick = { if (i > 0) { pids.removeAt(i); pids.add(i - 1, pid) } }, enabled = i > 0) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Ylös")
                    }
                    IconButton(onClick = { if (i < pids.size - 1) { pids.removeAt(i); pids.add(i + 1, pid) } },
                        enabled = i < pids.size - 1) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Alas")
                    }
                    IconButton(onClick = { pids.removeAt(i); labels.remove(pid) }) {
                        Icon(Icons.Filled.Close, "Poista perheestä")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Valitse perheen tuotteet")
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    val base = initial ?: ProductFamily(
                        id = Reko.newFamilyId(),
                        sort = (state.activeFamilies().maxOfOrNull { it.sort } ?: 0) + 1
                    )
                    onSave(base.copy(
                        name = name.trim(),
                        pids = pids.toList(),
                        labels = labels.filter { it.key in pids && it.value.isNotBlank() }
                    ))
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Tallenna") }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showAdd) {
        MemberPickerDialog(
            state = state,
            family = initial,
            selected = pids.toList(),
            onDismiss = { showAdd = false },
            onDone = { chosen ->
                // Keep the existing order, append new ones at the end.
                val keep = pids.filter { it in chosen }
                val added = chosen.filter { it !in keep }
                pids.clear(); pids.addAll(keep + added)
                showAdd = false
            }
        )
    }

    labelFor?.let { pid ->
        val p = byId[pid]
        var text by remember(pid) { mutableStateOf(labels[pid] ?: "") }
        AlertDialog(
            onDismissRequest = { labelFor = null },
            title = { Text("Lyhyt nimi perheessä") },
            text = {
                Column {
                    if (p != null) Text(p.name, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        text, { text = it }, singleLine = true,
                        label = { Text("Esim. Mieto 200 g") },
                        placeholder = { if (p != null) Text(Families.labelFor(p, draft.copy(labels = emptyMap()))) }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isBlank()) labels.remove(pid) else labels[pid] = text.trim()
                    labelFor = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { labelFor = null }) { Text("Peruuta") } }
        )
    }

    if (confirmDelete && initial != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Poista tuoteperhe") },
            text = {
                Text("Poistetaanko perhe \"${initial.name}\"? Tuotteet eivät poistu, ne siirtyvät " +
                    "valinnassa kohtaan Muut tuotteet. Poisto siirtyy työpöydälle synkronoinnissa.")
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete(initial) }) { Text("Poista") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Peruuta") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberPickerDialog(
    state: AppState,
    family: ProductFamily?,
    selected: List<String>,
    onDismiss: () -> Unit,
    onDone: (List<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }
    val products = state.activeProducts()
        .filter { Families.matches(state, it, query) }
        .sortedBy { it.name.lowercase() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text("Perheen tuotteet") },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Sulje") } },
                    actions = { TextButton(onClick = { onDone(chosen.toList()) }) { Text("Valmis (${chosen.size})") } }
                )
            }
        ) { pad ->
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                item {
                    OutlinedTextField(
                        query, { query = it }, label = { Text("Hae tuotetta") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                }
                items(products, key = { it.id }) { p ->
                    val on = p.id in chosen
                    val other = state.activeFamilies().filter { p.id in it.pids && it.id != family?.id }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { if (on) chosen.remove(p.id) else chosen.add(p.id) }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(on, { if (it) chosen.add(p.id) else chosen.remove(p.id) })
                        Column(Modifier.weight(1f)) {
                            Text(p.name)
                            if (other.isNotEmpty()) {
                                Text(
                                    "Myös perheessä: " + other.joinToString(", ") { it.name },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
