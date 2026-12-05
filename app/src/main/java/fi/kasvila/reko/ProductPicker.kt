package fi.kasvila.reko

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Info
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
 * v61: product families and the "Lisää tuotteita" picker.
 *
 * The order editors used to offer one long dropdown of every product, one
 * product per round trip. The picker groups the catalog by family (FavaDuja,
 * Favado …), puts the customer's usual products first, searches names, aliases,
 * families and groups, filters by group, diet and allergens, and lets several
 * products be counted up at once before they are added as order lines.
 */
object Families {

    const val FILTER_ALL = ""
    const val FILTER_OTHER = "__muut__"

    val DIET_LABELS = linkedMapOf("vegan" to "Vegaani", "gluten_free" to "Gluteeniton")

    /** Quantity step for one tap: half a kilo/litre for weighed goods. */
    fun step(unit: String): Double =
        if (unit == "kg" || unit == "g" || unit == "l" || unit == "dl") 0.5 else 1.0

    /** Products a picker may offer: in use, not deleted, not hidden here. */
    fun offered(state: AppState, includeHidden: Boolean = false): List<Product> {
        val hidden = state.hiddenProducts.toSet()
        return state.activeProducts().filter { includeHidden || it.id !in hidden }
    }

    /** The family's members in its own order, only those that can be offered. */
    fun members(fam: ProductFamily, products: List<Product>): List<Product> {
        val byId = products.associateBy { it.id }
        return fam.pids.distinct().mapNotNull { byId[it] }
    }

    /** "FavaDuja Extra Tulinen 200g" in family "FavaDuja" -> "Extra Tulinen 200g". */
    fun labelFor(p: Product, fam: ProductFamily?): String {
        if (fam == null) return p.name
        fam.labels[p.id]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val w = p.name.trim().split(Regex("\\s+"))
        val f = fam.name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (f.isNotEmpty() && w.size > f.size &&
            w.take(f.size).map { it.lowercase() } == f.map { it.lowercase() }
        ) {
            val rest = w.drop(f.size).joinToString(" ")
            return rest.replaceFirstChar { it.uppercase() }
        }
        return p.name
    }

    /** The first family a product belongs to (a product may be in several). */
    fun familyOf(state: AppState, pid: String): ProductFamily? =
        state.activeFamilies().firstOrNull { pid in it.pids }

    /** Products that are in no family: the "Muut tuotteet" group. */
    fun ungrouped(state: AppState, products: List<Product>): List<Product> {
        val taken = state.activeFamilies().flatMap { it.pids }.toSet()
        return products.filter { it.id !in taken }.sortedBy { it.name.lowercase() }
    }

    /** Narrow a product list to one family, "Muut tuotteet" or everything. */
    fun filterByFamily(state: AppState, products: List<Product>, filter: String): List<Product> =
        when (filter) {
            FILTER_ALL -> products
            FILTER_OTHER -> ungrouped(state, products)
            else -> state.activeFamilies().firstOrNull { it.id == filter }
                ?.let { members(it, products) } ?: products
        }

    /** The customer's most ordered products (REKO + home deliveries). */
    fun customerTop(state: AppState, customer: String, products: List<Product>, limit: Int = 6): List<Product> {
        val key = Customer.norm(customer)
        if (key.isEmpty()) return emptyList()
        val count = HashMap<String, Int>()
        val last = HashMap<String, String>()
        fun add(lines: List<Line>, date: String) {
            for (l in lines) {
                if (l.product_id.isBlank()) continue
                count[l.product_id] = (count[l.product_id] ?: 0) + 1
                if ((last[l.product_id] ?: "") < date) last[l.product_id] = date
            }
        }
        state.liveOrders.filter { !it.cancelled && Customer.norm(it.customer) == key }
            .forEach { add(it.lines, it.date) }
        state.liveDeliveries.filter { !it.cancelled && Customer.norm(it.customer) == key }
            .forEach { add(it.lines, it.deliveryDate.ifBlank { it.orderDate }) }
        val byId = products.associateBy { it.id }
        return count.keys
            .sortedWith(compareByDescending<String> { count[it] ?: 0 }.thenByDescending { last[it] ?: "" })
            .mapNotNull { byId[it] }
            .take(limit)
    }

    fun allergenList(p: Product): List<String> =
        p.allergens.split(",", ";").map { it.trim() }.filter { it.isNotEmpty() }

    private fun norm(s: String): String = s.lowercase().replace(Regex("\\s+"), " ").trim()

    /** Every word of the query must appear in the name, an alias, the family
     *  name or the group. */
    fun matches(state: AppState, p: Product, query: String): Boolean {
        val words = norm(query).split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val fams = state.activeFamilies().filter { p.id in it.pids }
        val hay = norm(
            (listOf(p.name, p.category) + p.aliases + (state.localAliases[p.id] ?: emptyList()) +
                fams.map { it.name } + fams.map { labelFor(p, it) }).joinToString(" ")
        )
        return words.all { hay.contains(it) }
    }

    /** Families the desktop would also suggest: active products that are in no
     *  family yet and share their first word, at least two per group. */
    fun suggest(state: AppState): List<Pair<String, List<String>>> {
        val taken = state.activeFamilies().flatMap { it.pids }.toSet()
        val groups = LinkedHashMap<String, MutableList<Product>>()
        for (p in state.activeProducts().sortedBy { it.name.lowercase() }) {
            if (p.id in taken) continue
            val w = p.name.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() ?: continue
            if (w.isEmpty()) continue
            groups.getOrPut(w) { ArrayList() }.add(p)
        }
        return groups.values.filter { it.size >= 2 }.map { ps ->
            val words = ps.map { it.name.trim().split(Regex("\\s+")) }
            val prefix = ArrayList<String>()
            val shortest = words.minOf { it.size }
            for (i in 0 until shortest) {
                val w = words[0][i]
                if (words.all { it[i].equals(w, ignoreCase = true) }) prefix.add(w) else break
            }
            (if (prefix.isNotEmpty()) prefix.joinToString(" ") else ps[0].name) to ps.map { it.id }
        }
    }

    /** Add picked lines to an order, adding to an existing line of the same
     *  product and price instead of creating a duplicate row. */
    fun mergeInto(lines: MutableList<Line>, picked: List<Line>) {
        for (n in picked) {
            val i = lines.indexOfFirst {
                n.product_id.isNotBlank() && it.product_id == n.product_id &&
                    it.unit_price == n.unit_price && it.unit == n.unit && !it.given
            }
            if (i >= 0) lines[i] = lines[i].copy(qty = lines[i].qty + n.qty)
            else lines.add(n)
        }
    }
}

private fun qtyText(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString()
    else String.format(java.util.Locale.US, "%.1f", v).replace(".", ",")

/**
 * Small "Tuoteperhe" dropdown that narrows the old "Valitse tuote" menu.
 * [value] is a family id, [Families.FILTER_OTHER] or [Families.FILTER_ALL].
 */
@Composable
fun FamilyFilterField(state: AppState, value: String, onChange: (String) -> Unit) {
    val fams = state.activeFamilies()
    if (fams.isEmpty()) return
    val keys = listOf(Families.FILTER_ALL) + fams.map { it.id } + Families.FILTER_OTHER
    val labels = listOf("Kaikki tuotteet") + fams.map { it.name.ifBlank { "(nimetön)" } } + "Muut tuotteet"
    val idx = keys.indexOf(value).coerceAtLeast(0)
    DropdownField(
        label = "Tuoteperhe",
        value = labels[idx],
        options = labels,
        editable = false,
        onSelectIndex = { onChange(keys[it]) }
    )
}

/**
 * The full-screen "Lisää tuotteita" picker. Returns the counted products as
 * order lines through [onAdd]; [onSetHidden] marks a product "ei tarjolla nyt"
 * on this phone (or back).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductPickerDialog(
    state: AppState,
    customer: String,
    onDismiss: () -> Unit,
    onAdd: (List<Line>) -> Unit,
    onSetHidden: (String, Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    val diets = remember { mutableStateListOf<String>() }
    val withoutAllergens = remember { mutableStateListOf<String>() }
    var showHidden by remember { mutableStateOf(false) }
    var allergenMenu by remember { mutableStateOf(false) }
    val qty = remember { mutableStateMapOf<String, Double>() }
    val order = remember { mutableStateListOf<String>() }        // pick order
    val expanded = remember { mutableStateListOf<String>() }
    var info by remember { mutableStateOf<Product?>(null) }

    val hidden = state.hiddenProducts.toSet()
    val all = Families.offered(state, includeHidden = true)
    val base = if (showHidden) all else all.filter { it.id !in hidden }
    val families = state.activeFamilies()
    val categories = all.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
    val allergens = all.flatMap { Families.allergenList(it) }
        .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    val byId = all.associateBy { it.id }

    val filtering = query.isNotBlank() || category != null || diets.isNotEmpty() || withoutAllergens.isNotEmpty()
    val filtered = base.filter { p ->
        Families.matches(state, p, query) &&
            (category == null || p.category.trim() == category) &&
            diets.all { it in p.diet } &&
            withoutAllergens.none { a -> Families.allergenList(p).any { it.equals(a, ignoreCase = true) } }
    }.sortedBy { it.name.lowercase() }

    fun setQty(p: Product, v: Double) {
        if (v <= 0.0) {
            qty.remove(p.id); order.remove(p.id)
        } else {
            if (p.id !in order) order.add(p.id)
            qty[p.id] = v
        }
    }
    fun plus(p: Product) = setQty(p, (qty[p.id] ?: 0.0) + Families.step(p.unit))
    fun minus(p: Product) = setQty(p, (qty[p.id] ?: 0.0) - Families.step(p.unit))

    val pickedCount = order.size
    val pickedTotal = order.sumOf { pid -> (byId[pid]?.price ?: 0.0) * (qty[pid] ?: 0.0) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text("Lisää tuotteita") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Sulje") }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (pickedCount > 0) {
                            TextButton(onClick = { qty.clear(); order.clear() }) { Text("Tyhjennä") }
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            enabled = pickedCount > 0,
                            onClick = {
                                onAdd(order.mapNotNull { pid ->
                                    val p = byId[pid] ?: return@mapNotNull null
                                    val q = qty[pid] ?: return@mapNotNull null
                                    Line(p.name, q, p.unit, p.price, p.id)
                                })
                            }
                        ) {
                            Text(
                                if (pickedCount == 0) "Valitse tuotteita"
                                else "Lisää $pickedCount tuotetta · ${Reko.money(pickedTotal, state.currency)}",
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        ) { pad ->
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        OutlinedTextField(
                            query, { query = it },
                            label = { Text("Hae tuotetta (nimi, perhe, lempinimi)") },
                            singleLine = true,
                            trailingIcon = {
                                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, "Tyhjennä haku")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Families.DIET_LABELS.forEach { (k, label) ->
                                FilterChip(
                                    selected = k in diets,
                                    onClick = { if (k in diets) diets.remove(k) else diets.add(k) },
                                    label = { Text(label) },
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }
                            if (allergens.isNotEmpty()) {
                                Box {
                                    FilterChip(
                                        selected = withoutAllergens.isNotEmpty(),
                                        onClick = { allergenMenu = true },
                                        label = {
                                            Text(
                                                if (withoutAllergens.isEmpty()) "Allergeenit"
                                                else "Ilman: " + withoutAllergens.joinToString(", "),
                                                maxLines = 1
                                            )
                                        },
                                        trailingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) },
                                        modifier = Modifier.padding(end = 6.dp)
                                    )
                                    DropdownMenu(expanded = allergenMenu, onDismissRequest = { allergenMenu = false }) {
                                        Text(
                                            "Näytä tuotteet, joissa EI ole:",
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                        allergens.forEach { a ->
                                            val on = withoutAllergens.any { it.equals(a, ignoreCase = true) }
                                            DropdownMenuItem(
                                                text = { Text(a) },
                                                leadingIcon = { if (on) Icon(Icons.Filled.Check, null) },
                                                onClick = {
                                                    if (on) withoutAllergens.removeAll { it.equals(a, ignoreCase = true) }
                                                    else withoutAllergens.add(a)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            categories.forEach { c ->
                                FilterChip(
                                    selected = category == c,
                                    onClick = { category = if (category == c) null else c },
                                    label = { Text(c) },
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }
                            if (hidden.isNotEmpty()) {
                                FilterChip(
                                    selected = showHidden,
                                    onClick = { showHidden = !showHidden },
                                    label = { Text("Piilotetut (${hidden.size})") },
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (filtering) {
                    item {
                        SectionTitle(
                            if (filtered.isEmpty()) "Ei osumia" else "Osumat (${filtered.size})"
                        )
                    }
                    items(filtered, key = { "f_" + it.id }) { p ->
                        PickRow(
                            p, Families.familyOf(state, p.id)?.let { f -> f.name + " · " + Families.labelFor(p, f) } ?: p.name,
                            qty[p.id] ?: 0.0, p.id in hidden, state.currency,
                            onPlus = { plus(p) }, onMinus = { minus(p) }, onInfo = { info = p }
                        )
                    }
                } else {
                    val top = Families.customerTop(state, customer, base)
                    if (top.isNotEmpty()) {
                        item { SectionTitle("Tälle asiakkaalle") }
                        items(top, key = { "t_" + it.id }) { p ->
                            PickRow(
                                p, p.name, qty[p.id] ?: 0.0, p.id in hidden, state.currency,
                                onPlus = { plus(p) }, onMinus = { minus(p) }, onInfo = { info = p }
                            )
                        }
                    }
                    if (families.isEmpty()) {
                        item {
                            Text(
                                "Tuoteperheitä ei ole vielä. Luo niitä kohdassa Asetukset → Tiedot ja " +
                                    "synkronointi → Tuoteperheet tai työpöytäohjelmassa (Tuoteperheet…).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    } else {
                        item { SectionTitle("Tuoteperheet") }
                    }
                    val groups = families.map { it.id to it.name.ifBlank { "(nimetön)" } } +
                        (Families.FILTER_OTHER to "Muut tuotteet")
                    for ((gid, gname) in groups) {
                        val fam = families.firstOrNull { it.id == gid }
                        val members = if (fam != null) Families.members(fam, base)
                        else Families.ungrouped(state, base)
                        if (members.isEmpty()) continue
                        val open = gid in expanded || (families.isEmpty() && gid == Families.FILTER_OTHER)
                        val chosen = members.count { (qty[it.id] ?: 0.0) > 0 }
                        item(key = "g_$gid") {
                            FamilyHeader(
                                gname, members.size, chosen, open,
                                onClick = { if (gid in expanded) expanded.remove(gid) else expanded.add(gid) }
                            )
                        }
                        if (open) {
                            items(members, key = { "m_${gid}_" + it.id }) { p ->
                                PickRow(
                                    p, Families.labelFor(p, fam), qty[p.id] ?: 0.0, p.id in hidden,
                                    state.currency, indent = true,
                                    onPlus = { plus(p) }, onMinus = { minus(p) }, onInfo = { info = p }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    info?.let { p ->
        val isHidden = p.id in hidden
        val fams = families.filter { p.id in it.pids }
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text(p.name) },
            text = {
                Column {
                    Text("${Reko.money(p.price, state.currency)} / ${p.unit}", fontWeight = FontWeight.Bold)
                    if (fams.isNotEmpty()) Text("Tuoteperhe: " + fams.joinToString(", ") { it.name })
                    if (p.category.isNotBlank()) Text("Ryhmä: ${p.category}")
                    val d = p.diet.mapNotNull { Families.DIET_LABELS[it] }
                    if (d.isNotEmpty()) Text(d.joinToString(" · "))
                    Text(
                        if (p.allergens.isNotBlank()) "Allergeenit: ${p.allergens}"
                        else "Allergeenit: ei tiedossa (päivittyy työpöydältä)"
                    )
                    if (p.aliases.isNotEmpty()) {
                        Text(
                            "Lempinimet: " + p.aliases.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (isHidden) "Tuote on piilotettu tilausten valinnasta tässä puhelimessa."
                        else "Jos tuote ei ole nyt tarjolla (esim. sesonki), voit piilottaa sen " +
                            "valinnasta. Vanhat tilaukset säilyvät.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { onSetHidden(p.id, !isHidden); info = null }) {
                    Text(if (isHidden) "Palauta valintaan" else "Piilota (ei tarjolla nyt)")
                }
            },
            dismissButton = { TextButton(onClick = { info = null }) { Text("Sulje") } }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)
    )
}

@Composable
private fun FamilyHeader(name: String, count: Int, chosen: Int, open: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { onClick() }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "$count tuotetta" + if (chosen > 0) " · $chosen valittu" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (chosen > 0) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                if (open) "Sulje" else "Avaa"
            )
        }
    }
}

@Composable
private fun PickRow(
    p: Product,
    title: String,
    qty: Double,
    hidden: Boolean,
    currency: String,
    indent: Boolean = false,
    onPlus: () -> Unit,
    onMinus: () -> Unit,
    onInfo: () -> Unit
) {
    val selected = qty > 0
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onPlus() }
            .padding(start = if (indent) 28.dp else 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            val bits = buildList {
                add("${Reko.money(p.price, currency)} / ${p.unit}")
                p.diet.mapNotNull { Families.DIET_LABELS[it] }.forEach { add(it) }
                if (hidden) add("piilotettu")
            }
            Text(
                bits.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onInfo) { Icon(Icons.Outlined.Info, "Tiedot") }
        if (selected) {
            FilledTonalIconButton(onClick = onMinus) { Icon(Icons.Filled.Remove, "Vähennä") }
            Text(
                qtyText(qty),
                modifier = Modifier.widthIn(min = 36.dp).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        FilledTonalIconButton(onClick = onPlus) { Icon(Icons.Filled.Add, "Lisää") }
    }
}
