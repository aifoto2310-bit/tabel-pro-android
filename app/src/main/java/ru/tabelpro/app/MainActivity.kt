package ru.tabelpro.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import kotlinx.coroutines.launch
import ru.tabelpro.app.data.*
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.Locale
import android.content.Context

private const val GREEN = 0xFF176B4B
private data class UserSettings(
    val rate: Double = 690.0,
    val overtimeCoef: Double = 1.5,
    val shiftHours: Double = 8.0,
    val taxEnabled: Boolean = false,
    val taxRate: Double = 13.0
)
private data class PayPeriod(val start: String, val end: String?, val color: Long)
private data class BackupData(val shifts: List<WorkShift>, val payments: List<Payment>, val food: List<FoodExpense>, val settings: UserSettings)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(GREEN))) { TabelProApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabelProApp() {
    val context = LocalContext.current
    val db = remember { AppDatabase.get(context) }
    val dao = remember { db.dao() }
    val prefs = remember { context.getSharedPreferences("tabel-pro-settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var shifts by remember { mutableStateOf(emptyList<WorkShift>()) }
    var payments by remember { mutableStateOf(emptyList<Payment>()) }
    var food by remember { mutableStateOf(emptyList<FoodExpense>()) }
    var settings by remember { mutableStateOf(readSettings(prefs)) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var periodMode by remember { mutableStateOf("Месяц") }
    var periodMenuExpanded by remember { mutableStateOf(false) }
    var customStart by remember { mutableStateOf(YearMonth.now().atDay(1).toString()) }
    var customEnd by remember { mutableStateOf(YearMonth.now().atEndOfMonth().toString()) }
    var tab by remember { mutableIntStateOf(0) }
    var dialogKind by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf<String?>(null) }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var hours by remember { mutableStateOf("8") }
    var overtime by remember { mutableStateOf("0") }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var paymentType by remember { mutableStateOf("Аванс") }
    var rateInput by remember { mutableStateOf(settings.rate.toString()) }
    var coefInput by remember { mutableStateOf(settings.overtimeCoef.toString()) }
    var shiftInput by remember { mutableStateOf(settings.shiftHours.toString()) }
    var taxInput by remember { mutableStateOf(settings.taxRate.toString()) }
    var showSettings by remember { mutableStateOf(false) }
    var periods by remember {
        mutableStateOf(
            runCatching {
                Gson().fromJson(
                    prefs.getString("pay_periods", "[]"),
                    Array<PayPeriod>::class.java
                ).toList()
            }.getOrDefault(emptyList())
        )
    }
    var selectedCalendarDate by remember { mutableStateOf<String?>(null) }
    var calendarDialogMode by remember { mutableStateOf("info") }
    val periodColors = listOf(
        0xFFBBDEFB, 0xFFC8E6C9, 0xFFFFE0B2,
        0xFFE1BEE7, 0xFFB2DFDB, 0xFFFFCDD2
    )
    fun savePeriods(value: List<PayPeriod>) {
        periods = value
        prefs.edit().putString("pay_periods", Gson().toJson(value)).apply()
    }

    fun refresh() { scope.launch { shifts = dao.shifts(); payments = dao.payments(); food = dao.food() } }
    fun savePrefs(s: UserSettings) { settings = s; prefs.edit().putString("settings", Gson().toJson(s)).apply() }
    LaunchedEffect(Unit) { refresh() }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val payload = BackupData(dao.shifts(), dao.payments(), dao.food(), settings)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(Gson().toJson(payload)) }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("Не удалось прочитать файл")
                val backup = Gson().fromJson(raw, BackupData::class.java) ?: error("Неверный файл копии")
                dao.clearShifts(); dao.clearPayments(); dao.clearFood()
                backup.shifts.orEmpty().forEach { dao.putShift(it) }
                backup.payments.orEmpty().forEach { dao.putPayment(it) }
                backup.food.orEmpty().forEach { dao.putFood(it) }
                backup.settings?.let { savePrefs(it) }
            }.onSuccess { refresh() }
        }
    }

    val periodStart = when (periodMode) {
        "1–15" -> month.atDay(1)
        "16–конец" -> month.atDay(16)
        "Произвольный" -> runCatching { LocalDate.parse(customStart) }.getOrDefault(month.atDay(1))
        else -> month.atDay(1)
    }
    val periodEnd = when (periodMode) {
        "1–15" -> month.atDay(15)
        "16–конец" -> month.atEndOfMonth()
        "Произвольный" -> runCatching { LocalDate.parse(customEnd) }.getOrDefault(month.atEndOfMonth())
        else -> month.atEndOfMonth()
    }
    val validPeriod = !periodEnd.isBefore(periodStart)
    fun inPeriod(value: String): Boolean {
        if (!validPeriod) return false
        val parsed = runCatching { LocalDate.parse(value) }.getOrNull() ?: return false
        return !parsed.isBefore(periodStart) && !parsed.isAfter(periodEnd)
    }
    val mShifts = shifts.filter { inPeriod(it.date) }
    val mPayments = payments.filter { inPeriod(it.date) }
    val mFood = food.filter { inPeriod(it.date) }
    val calendarShifts = shifts.filter { it.date.startsWith(month.toString()) }
    val regularHours = mShifts.sumOf { it.hours }
    val overtimeHours = mShifts.sumOf { it.overtime }
    val regularPay = mShifts.sumOf { it.hours * it.rate }
    val overtimePay = mShifts.sumOf { it.overtime * it.rate * settings.overtimeCoef }
    val earned = regularPay + overtimePay
    val tax = if (settings.taxEnabled) earned * settings.taxRate.coerceIn(0.0, 100.0) / 100.0 else 0.0
    val paid = mPayments.sumOf { it.amount }
    val foodSum = mFood.sumOf { it.amount }
    val balance = earned - tax - paid - foodSum

    fun openEntry(kind: String, id: String? = null, selectedDate: String = LocalDate.now().toString()) {
        editId = id; dialogKind = kind
        val shift = shifts.find { it.id == id }; val payment = payments.find { it.id == id }; val expense = food.find { it.id == id }
        date = shift?.date ?: payment?.date ?: expense?.date ?: selectedDate
        hours = shift?.hours?.toString() ?: settings.shiftHours.toString()
        overtime = shift?.overtime?.toString() ?: "0"
        amount = payment?.amount?.toString() ?: expense?.amount?.toString() ?: ""
        note = shift?.note ?: payment?.note ?: expense?.note ?: ""
        paymentType = if (payment?.type == "Зарплата") "Зарплата" else "Аванс"
    }

    Scaffold(
        topBar = { TopAppBar(title = { Column { Text("Табель PRO", fontWeight = FontWeight.Bold); Text("Личный учёт времени и зарплаты", style = MaterialTheme.typography.labelSmall) } }, actions = { IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Настройки") } }) },
        bottomBar = { NavigationBar { listOf("Главная", "Календарь", "Смены", "Деньги").forEachIndexed { i, label -> NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(listOf(Icons.Default.Home, Icons.Default.CalendarMonth, Icons.Default.AccessTime, Icons.Default.AccountBalanceWallet)[i], null) }, label = { Text(label) }) } } }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹") }
                Text(month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ru")).replaceFirstChar { it.uppercase() } + " " + month.year, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { month = month.plusMonths(1) }) { Text("›") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Button(onClick = { periodMenuExpanded = true }) {
                        Text("Период: $periodMode")
                    }
                    DropdownMenu(
                        expanded = periodMenuExpanded,
                        onDismissRequest = { periodMenuExpanded = false }
                    ) {
                        listOf("Месяц", "1–15", "16–конец", "Произвольный").forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    periodMode = option
                                    periodMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
            if (periodMode == "Произвольный") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customStart,
                        onValueChange = { customStart = it },
                        label = { Text("С даты") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = customEnd,
                        onValueChange = { customEnd = it },
                        label = { Text("По дату") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (!validPeriod) {
                Text(
                    "Дата окончания не может быть раньше даты начала",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            when (tab) {
                0 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                    item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { StatCard("Остаток к получению", money(balance), true, Modifier.weight(1f)); StatCard("Начислено", money(earned), false, Modifier.weight(1f)) } }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { StatCard("Отработано", "${fmt(regularHours)} ч", false, Modifier.weight(1f)); StatCard("Переработка", "${fmt(overtimeHours)} ч", false, Modifier.weight(1f)) } }
                    item { Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Column(Modifier.weight(1f)) { Text("Подоходный налог", fontWeight = FontWeight.SemiBold); Text(if (settings.taxEnabled) "Удерживается ${fmt(settings.taxRate)}%" else "Удержание выключено", style = MaterialTheme.typography.bodySmall) }; Switch(settings.taxEnabled, { savePrefs(settings.copy(taxEnabled = it)) }) }; HorizontalDivider(); SummaryLine("Обычные часы", money(regularPay)); SummaryLine("Переработки × ${fmt(settings.overtimeCoef)}", money(overtimePay)); SummaryLine("Налог", "−${money(tax)}"); SummaryLine("Выплаты", "−${money(paid)}"); SummaryLine("Столовая", "−${money(foodSum)}") } } }
                    item { Text("Быстро добавить", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { openEntry("shift") }, modifier = Modifier.weight(1f)) { Text("＋ Смена") }; OutlinedButton(onClick = { openEntry("payment") }, modifier = Modifier.weight(1f)) { Text("＋ Выплата") }; OutlinedButton(onClick = { openEntry("food") }, modifier = Modifier.weight(1f)) { Text("＋ Столовая") } } }
                    item { Text("Последние записи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                    items(mShifts.take(5)) { s -> EntryRow("${s.date} · Смена", "${fmt(s.hours)} ч + ${fmt(s.overtime)} ч переработки", money(s.hours*s.rate+s.overtime*s.rate*settings.overtimeCoef), { openEntry("shift", s.id) }, { scope.launch { dao.deleteShift(s.id); refresh() } }) }
                }
                1 -> LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                    item {
                        Text("Календарь", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        CalendarMonth(
                            month,
                            calendarShifts.groupBy { it.date }.mapValues { e ->
                                e.value.sumOf { it.hours + it.overtime }
                            },
                            calendarShifts.groupBy { it.date }.mapValues { e ->
                                e.value.map { it.note }.filter { it.isNotBlank() }
                                    .distinct().joinToString(" · ")
                            },
                            periods,
                            onDay = { d ->
                                selectedCalendarDate = d
                                calendarDialogMode = "info"
                            },
                            onLongDay = { d ->
                                selectedCalendarDate = d
                                calendarDialogMode = "period"
                            }
                        )
                    }
                    item {
                        Spacer(Modifier.height(12.dp))
                        Text("Периоды работы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        periods.sortedByDescending { it.start }.forEach { p ->
                            val finish = p.end ?: "Открыт"
                            TextButton(onClick = {
                                customStart = p.start
                                customEnd = p.end ?: LocalDate.now().toString()
                                periodMode = "Произвольный"
                            }) {
                                Text("${p.start} — $finish")
                            }
                        }
                    }
                }
                2 -> LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                    item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("Рабочие смены", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Button(onClick = { openEntry("shift") }) { Text("＋ Смена") } } }
                    if (mShifts.isEmpty()) item { EmptyText("Смен за этот месяц пока нет") }
                    items(mShifts) { s -> EntryRow("${s.date} · Смена", "${fmt(s.hours)} ч · переработка ${fmt(s.overtime)} ч · ставка ${money(s.rate)}", money(s.hours*s.rate+s.overtime*s.rate*settings.overtimeCoef), { openEntry("shift", s.id) }, { scope.launch { dao.deleteShift(s.id); refresh() } }) }
                }
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                    item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("Выплаты", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Button(onClick = { openEntry("payment") }) { Text("＋ Выплата") } } }
                    if (mPayments.isEmpty()) item { EmptyText("Выплат пока нет") }
                    items(mPayments) { p -> EntryRow("${p.date} · ${p.type}", p.note, money(p.amount), { openEntry("payment", p.id) }, { scope.launch { dao.deletePayment(p.id); refresh() } }) }
                    item { Spacer(Modifier.height(18.dp)); Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("Столовая", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); OutlinedButton(onClick = { openEntry("food") }) { Text("＋ Расход") } } }
                    if (mFood.isEmpty()) item { EmptyText("Расходов пока нет") }
                    items(mFood) { f -> EntryRow("${f.date} · Столовая", f.note, "−${money(f.amount)}", { openEntry("food", f.id) }, { scope.launch { dao.deleteFood(f.id); refresh() } }) }
                    item { Spacer(Modifier.height(20.dp)); OutlinedButton(onClick = { exportLauncher.launch("tabel-pro-backup.json") }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FileUpload, null); Spacer(Modifier.width(8.dp)); Text("Экспорт резервной копии") }; OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FileDownload, null); Spacer(Modifier.width(8.dp)); Text("Восстановить из копии") } }
                }
            }
        }
    }

    if (selectedCalendarDate != null) {
        val chosen = selectedCalendarDate!!
        val dayShifts = shifts.filter { it.date == chosen }
        val dayPayments = payments.filter { it.date == chosen }
        val dayFood = food.filter { it.date == chosen }
        val active = periods.lastOrNull { it.end == null }
        val chosenDate = LocalDate.parse(chosen)

        if (calendarDialogMode == "info") {
            AlertDialog(
                onDismissRequest = { selectedCalendarDate = null },
                title = { Text("Информация за $chosen") },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (dayShifts.isEmpty()) Text("Смен нет")
                        dayShifts.forEach { shift ->
                            Text("Смена: ${fmt(shift.hours)} ч")
                            Text("Переработка: ${fmt(shift.overtime)} ч")
                            if (shift.note.isNotBlank()) Text("Примечание: ${shift.note}")
                        }
                        dayPayments.forEach {
                            Text("${it.type}: ${money(it.amount)}")
                            if (it.note.isNotBlank()) Text(it.note)
                        }
                        dayFood.forEach {
                            Text("Столовая: ${money(it.amount)}")
                            if (it.note.isNotBlank()) Text(it.note)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        selectedCalendarDate = null
                        openEntry("shift", dayShifts.firstOrNull()?.id, chosen)
                    }) {
                        Text(if (dayShifts.isEmpty()) "Добавить смену" else "Изменить смену")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { selectedCalendarDate = null }) { Text("Закрыть") }
                }
            )
        } else {
            AlertDialog(
                onDismissRequest = { selectedCalendarDate = null },
                title = { Text("Расчётный период") },
                text = { Text("Дата: $chosen\nВыбери начало нового периода или дату его окончания.") },
                confirmButton = {
                    TextButton(
                        enabled = active == null ||
                            chosenDate.isAfter(LocalDate.parse(active.start)),
                        onClick = {
                            val updated = periods.map {
                                if (it.end == null) it.copy(
                                    end = chosenDate.minusDays(1).toString()
                                ) else it
                            }
                            val color = periodColors[periods.size % periodColors.size]
                            savePeriods(updated + PayPeriod(chosen, null, color))
                            customStart = chosen
                            customEnd = LocalDate.now().toString()
                            periodMode = "Произвольный"
                            selectedCalendarDate = null
                        }
                    ) { Text(if (active == null) "Начать период" else "Новый период") }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            enabled = active != null &&
                                !chosenDate.isBefore(LocalDate.parse(active.start)),
                            onClick = {
                                if (active != null) {
                                    savePeriods(periods.map {
                                        if (it == active) it.copy(end = chosen) else it
                                    })
                                    customStart = active.start
                                    customEnd = chosen
                                    periodMode = "Произвольный"
                                }
                                selectedCalendarDate = null
                            }
                        ) { Text("Закончить период") }
                        TextButton(onClick = {
                            selectedCalendarDate = null
                        }) { Text("Отмена") }
                    }
                }
            )
        }
    }

    if (dialogKind != null) {
        val kind = dialogKind!!
        AlertDialog(onDismissRequest = { dialogKind = null }, title = { Text(when(kind) { "shift" -> "Рабочая смена"; "payment" -> "Выплата"; else -> "Столовая" }) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(date, { date = it }, label = { Text("Дата (ГГГГ-ММ-ДД)") }, singleLine = true)
                if (kind == "shift") { OutlinedTextField(hours, { hours = it }, label = { Text("Обычные часы") }); OutlinedTextField(overtime, { overtime = it }, label = { Text("Переработка, часов") }) }
                else { if (kind == "payment") { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(paymentType == "Аванс", { paymentType = "Аванс" }, label = { Text("Аванс") }); FilterChip(paymentType == "Зарплата", { paymentType = "Зарплата" }, label = { Text("Зарплата") }) } }; OutlinedTextField(amount, { amount = it }, label = { Text("Сумма, ₽") }) }
                OutlinedTextField(note, { note = it }, label = { Text("Примечание") })
            } }, confirmButton = { TextButton(onClick = {
                val id = editId ?: UUID.randomUUID().toString()
                scope.launch {
                    if (kind == "shift") dao.putShift(WorkShift(id, date, hours.toDoubleOrNull() ?: 0.0, overtime.toDoubleOrNull() ?: 0.0, shifts.find { it.id == id }?.rate ?: settings.rate, note))
                    else if (kind == "payment") dao.putPayment(Payment(id, date, paymentType, amount.toDoubleOrNull() ?: 0.0, note))
                    else dao.putFood(FoodExpense(id, date, amount.toDoubleOrNull() ?: 0.0, note))
                    refresh(); dialogKind = null
                }
            }) { Text("Сохранить") } }, dismissButton = { TextButton(onClick = { dialogKind = null }) { Text("Отмена") } })
    }

    if (showSettings) AlertDialog(onDismissRequest = { showSettings = false }, title = { Text("Настройки") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(rateInput, { rateInput = it }, label = { Text("Часовая ставка, ₽") }); OutlinedTextField(coefInput, { coefInput = it }, label = { Text("Коэффициент переработки") }); OutlinedTextField(shiftInput, { shiftInput = it }, label = { Text("Обычная смена, часов") }); OutlinedTextField(taxInput, { taxInput = it }, label = { Text("Подоходный налог, %") }); Row(verticalAlignment = Alignment.CenterVertically) { Text("Удерживать налог", Modifier.weight(1f)); Switch(settings.taxEnabled, { savePrefs(settings.copy(taxEnabled = it)) }) }
        Text("Изменение ставки применяется только к новым сменам. Ставка старых смен сохраняется.", style = MaterialTheme.typography.bodySmall)
    } }, confirmButton = { TextButton(onClick = { savePrefs(settings.copy(rate = rateInput.toDoubleOrNull() ?: settings.rate, overtimeCoef = coefInput.toDoubleOrNull() ?: settings.overtimeCoef, shiftHours = shiftInput.toDoubleOrNull() ?: settings.shiftHours, taxRate = (taxInput.toDoubleOrNull() ?: settings.taxRate).coerceIn(0.0,100.0))); showSettings = false }) { Text("Сохранить") } }, dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Закрыть") } })
}

private fun readSettings(prefs: android.content.SharedPreferences): UserSettings = runCatching { Gson().fromJson(prefs.getString("settings", null), UserSettings::class.java) }.getOrNull() ?: UserSettings()
private fun money(v: Double) = String.format(Locale("ru", "RU"), "%,.0f ₽", v).replace(',', ' ')
private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else String.format(Locale.US, "%.1f", v)

@Composable private fun StatCard(label: String, value: String, primary: Boolean, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)) { Column(Modifier.padding(14.dp)) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (primary) MaterialTheme.colorScheme.onPrimary.copy(alpha=.8f) else MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant) } }
}
@Composable private fun SummaryLine(label: String, value: String) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(label, style = MaterialTheme.typography.bodyMedium); Text(value, fontWeight = FontWeight.SemiBold) } }
@Composable private fun EmptyText(s: String) { Text(s, Modifier.fillMaxWidth().padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
@Composable private fun EntryRow(title: String, subtitle: String, value: String, edit: () -> Unit, delete: () -> Unit) { Card(Modifier.fillMaxWidth().padding(vertical=4.dp)) { Column(Modifier.padding(12.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text(value, fontWeight = FontWeight.Bold) }; Row { TextButton(onClick = edit) { Text("Изменить") }; TextButton(onClick = delete) { Text("Удалить", color = MaterialTheme.colorScheme.error) } } } } }

@Composable private fun CalendarMonth(
    month: YearMonth,
    hoursByDate: Map<String, Double>,
    notesByDate: Map<String, String>,
    periods: List<PayPeriod>,
    onDay: (String) -> Unit,
    onLongDay: (String) -> Unit
) {
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value - 1
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row {
            listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach {
                Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { rowIndex ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(7) { col ->
                    val dayNum = rowIndex * 7 + col - offset + 1
                    if (dayNum in 1..month.lengthOfMonth()) {
                        val d = month.atDay(dayNum).toString()
                        val date = LocalDate.parse(d)
                        val period = periods.firstOrNull { p ->
                            !date.isBefore(LocalDate.parse(p.start)) &&
                            (p.end == null || !date.isAfter(LocalDate.parse(p.end)))
                        }
                        val bg = period?.let {
                            androidx.compose.ui.graphics.Color(it.color)
                        } ?: if (col >= 5) MaterialTheme.colorScheme.surfaceVariant
                           else MaterialTheme.colorScheme.surface
                        val h = hoursByDate[d]
                        val note = notesByDate[d]

                        Column(
                            Modifier.weight(1f)
                                .height(66.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bg)
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(8.dp)
                                )
                                .pointerInput(d) {
                                    detectTapGestures(
                                        onTap = { onDay(d) },
                                        onLongPress = { onLongDay(d) }
                                    )
                                }
                                .padding(2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(dayNum.toString(), style = MaterialTheme.typography.bodyMedium)
                            if (h != null) {
                                Text("${fmt(h)} ч", style = MaterialTheme.typography.labelSmall)
                            }
                            if (!note.isNullOrBlank()) {
                                Text(
                                    "✎ $note",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Text(
            "Короткое нажатие — информация за день. Долгое нажатие — управление периодом.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
