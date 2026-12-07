package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.Customer
import com.example.data.local.MeterReading
import com.example.data.remote.CloudCustomer
import com.example.data.remote.CloudReading
import com.example.data.remote.TeamSyncRepository
import com.example.data.remote.TeamWorkspace
import com.example.data.repository.MeterRepository
import com.example.util.AppBrandingConfig
import com.example.util.AppBrandingManager
import com.example.util.AppIconStyle
import com.example.util.AppUpdateChecker
import com.example.util.AppUpdateInfo
import com.example.util.AppVisualTheme
import com.example.util.BackupParsedData
import com.example.util.BackupRestoreHelper
import com.example.util.DriveBackupConfig
import com.example.util.DriveBackupFrequency
import com.example.util.DriveBackupSnapshot
import com.example.util.ExcelBackupRestoreHelper
import com.example.util.ExcelExportGenerator
import com.example.util.FileShareHelper
import com.example.util.GoogleDriveBackupManager
import com.example.util.GoogleSheetSyncConfig
import com.example.util.GoogleSheetSyncHelper
import com.example.util.ParsedSheetTab
import com.example.util.PdfReportGenerator
import com.example.util.PowerFactorCalculator
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DateFilter(val labelEn: String, val labelHi: String) {
    ALL("All Time", "सर्व"),
    THIS_MONTH("This Month", "हा महिना"),
    LAST_7_DAYS("Last 7 Days", "मागील ७ दिवस")
}

data class MeterUiState(
    val currentTab: Int = 0, // 0: Dashboard, 1: Past Readings, 2: Customers, 3: Export & Restore Setting
    val customers: List<Customer> = emptyList(),
    val selectedCustomer: Customer? = null,
    val readings: List<MeterReading> = emptyList(),
    val latestReading: MeterReading? = null,
    val dateFilter: DateFilter = DateFilter.ALL,
    val isSortDescending: Boolean = true,
    val searchQuery: String = "",
    val showAddReadingDialog: Boolean = false,
    val isInputScreenOpen: Boolean = false,
    val readingToEdit: MeterReading? = null,
    val showCustomerDialog: Boolean = false,
    val customerToEdit: Customer? = null,
    val showCustomerListDialog: Boolean = false,
    val showExportDialog: Boolean = false,
    val showPfGuideDialog: Boolean = false,
    val showKvarCalculatorDialog: Boolean = false,
    val kvarSelectedReading: MeterReading? = null,
    val showRestoreConfirmDialog: Boolean = false,
    val pendingRestoreData: BackupParsedData? = null,
    val showDriveRestoreDialog: Boolean = false,
    val driveSnapshots: List<DriveBackupSnapshot> = emptyList(),
    val isHindi: Boolean = true,
    val statusMessage: String? = null,
    val dbStats: Triple<Int, Int, Double>? = null,
    val driveConfig: DriveBackupConfig = DriveBackupConfig(),
    val isDriveSyncing: Boolean = false,
    val activeWorkspace: TeamWorkspace? = null,
    val userWorkspaces: List<TeamWorkspace> = emptyList(),
    val cloudCustomers: List<CloudCustomer> = emptyList(),
    val cloudReadings: List<CloudReading> = emptyList(),
    val showTeamSyncDialog: Boolean = false,
    val isTeamSyncLoading: Boolean = false,
    val currentUserName: String = "",
    val currentUserEmail: String = "",
    val brandingConfig: AppBrandingConfig = AppBrandingConfig(),
    val showBrandingDialog: Boolean = false,
    val sheetSyncConfig: GoogleSheetSyncConfig = GoogleSheetSyncConfig(),
    val showGoogleSheetSyncDialog: Boolean = false,
    val isSheetSyncing: Boolean = false,
    val availableUpdate: AppUpdateInfo? = null,
    val showUpdateDialog: Boolean = false,
    val isCheckingUpdate: Boolean = false
)

class MeterViewModel(
    private val repository: MeterRepository,
    private val driveManager: GoogleDriveBackupManager,
    private val teamSyncRepository: TeamSyncRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MeterUiState(
            isHindi = driveManager.isMarathiLanguage(),
            driveConfig = driveManager.getConfig(),
            driveSnapshots = driveManager.getAvailableDriveSnapshots()
        )
    )
    val uiState: StateFlow<MeterUiState> = _uiState.asStateFlow()

    private var readingsJob: Job? = null
    private var lastAutoUpdateCheckMillis: Long = 0L

    init {
        // Observe customers
        viewModelScope.launch {
            repository.allCustomers.collectLatest { customerList ->
                val currentSelected = _uiState.value.selectedCustomer
                val newSelected = when {
                    customerList.isEmpty() -> null
                    currentSelected != null && customerList.any { it.id == currentSelected.id } -> {
                        customerList.first { it.id == currentSelected.id }
                    }
                    else -> customerList.first()
                }

                _uiState.update {
                    it.copy(
                        customers = customerList,
                        selectedCustomer = newSelected
                    )
                }

                if (newSelected != null) {
                    observeReadingsForCustomer(newSelected.id)
                } else {
                    readingsJob?.cancel()
                    _uiState.update {
                        it.copy(
                            readings = emptyList(),
                            latestReading = null
                        )
                    }
                }
                refreshDbStats()

                // Ensure an initial Google Drive Cloud Backup snapshot exists when data is present
                if (customerList.isNotEmpty() && driveManager.getAvailableDriveSnapshots().isEmpty()) {
                    val allReadings = repository.getAllReadingsList()
                    if (allReadings.isNotEmpty()) {
                        driveManager.createAutoCloudSnapshot(
                            customers = customerList,
                            readings = allReadings,
                            triggerType = "Initial Auto Cloud Backup"
                        )
                        refreshDriveConfig()
                    }
                }
            }
        }

        initializeColleagueCloudSync()
    }

    private fun initializeColleagueCloudSync() {
        val syncRepo = teamSyncRepository ?: return
        val currentUser = try {
            Firebase.auth.currentUser
        } catch (_: Exception) {
            null
        } ?: return

        val displayName = currentUser.displayName?.takeIf { it.isNotBlank() }
            ?: currentUser.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "वैभव (Team Member)"
        val email = currentUser.email ?: ""

        _uiState.update {
            it.copy(
                currentUserName = displayName,
                currentUserEmail = email
            )
        }

        // 1. Observe user's shared workspaces (or bootstrap default workspace)
        viewModelScope.launch {
            try {
                syncRepo.observeUserWorkspaces().collectLatest { workspaces ->
                    if (workspaces.isEmpty()) {
                        val defaultCode = syncRepo.generateDefaultInviteCode(currentUser.uid)
                        val created = syncRepo.createOrGetWorkspace(
                            inviteCode = defaultCode,
                            teamName = "$displayName टीम",
                            userDisplayName = displayName
                        ).getOrNull()
                        if (created != null) {
                            _uiState.update {
                                it.copy(
                                    activeWorkspace = created,
                                    userWorkspaces = listOf(created)
                                )
                            }
                            pushAllLocalRecordsToWorkspace(created, displayName)
                        }
                    } else {
                        val currentActive = _uiState.value.activeWorkspace
                        val selectedWs = if (currentActive != null) {
                            workspaces.find { it.inviteCode == currentActive.inviteCode } ?: workspaces.first()
                        } else {
                            workspaces.first()
                        }
                        _uiState.update {
                            it.copy(
                                activeWorkspace = selectedWs,
                                userWorkspaces = workspaces
                            )
                        }
                        syncRepo.propagateWorkspaceMembersToExistingRecords(selectedWs)
                    }
                }
            } catch (_: Exception) {
                // Handled by FirestoreErrorHandler
            }
        }

        // 2. Observe shared customers from colleagues in real time and merge into local Room DB
        viewModelScope.launch {
            try {
                syncRepo.observeSharedCustomers().collectLatest { cloudCustomers ->
                    _uiState.update { it.copy(cloudCustomers = cloudCustomers) }
                    mergeCloudCustomersIntoLocalDb(cloudCustomers)
                }
            } catch (_: Exception) {
                // Handled by FirestoreErrorHandler
            }
        }

        // 3. Observe shared meter readings from colleagues in real time and merge into local Room DB
        viewModelScope.launch {
            try {
                syncRepo.observeSharedReadings().collectLatest { cloudReadings ->
                    _uiState.update { it.copy(cloudReadings = cloudReadings) }
                    mergeCloudReadingsIntoLocalDb(cloudReadings, currentUser.uid)
                }
            } catch (_: Exception) {
                // Handled by FirestoreErrorHandler
            }
        }
    }

    private fun isGenericMeterString(meter: String): Boolean {
        val m = meter.trim().uppercase()
        return m.isEmpty() ||
            m == "UNKNOWN" ||
            m == "N/A" ||
            m == "MTR-N/A" ||
            m.startsWith("SHEET-MTR-") ||
            Regex("^MTR-\\d+$").matches(m)
    }

    private fun isMatchingCustomer(
        local: Customer,
        remoteName: String,
        remoteMeter: String
    ): Boolean {
        val lName = local.name.trim()
        val rName = remoteName.trim()
        if (!lName.equals(rName, ignoreCase = true)) return false

        val lMeter = local.meterNumber.trim()
        val rMeter = remoteMeter.trim()
        return lMeter.equals(rMeter, ignoreCase = true) ||
            isGenericMeterString(lMeter) ||
            isGenericMeterString(rMeter)
    }

    private suspend fun mergeCloudCustomersIntoLocalDb(cloudCustomers: List<CloudCustomer>) {
        if (cloudCustomers.isEmpty()) return
        val deletedNames = driveManager.getDeletedCustomerNames()
        val localCustomers = repository.getAllCustomersList().toMutableList()
        for (cc in cloudCustomers) {
            if (cc.name.trim().lowercase() in deletedNames) continue
            val match = localCustomers.find { isMatchingCustomer(it, cc.name, cc.meterNumber) }
            if (match == null) {
                val newCust = Customer(
                    name = cc.name.trim(),
                    address = cc.address.trim(),
                    meterNumber = cc.meterNumber.trim(),
                    consumerNumber = cc.consumerNumber.trim(),
                    phoneNumber = cc.phoneNumber.trim(),
                    connectionType = cc.connectionType,
                    sanctionedLoad = cc.sanctionedLoad.trim()
                )
                val newId = repository.insertCustomer(newCust)
                localCustomers.add(newCust.copy(id = newId))
            }
        }
    }

    private suspend fun mergeCloudReadingsIntoLocalDb(
        cloudReadings: List<CloudReading>,
        currentUid: String
    ) {
        if (cloudReadings.isEmpty()) return
        val deletedNames = driveManager.getDeletedCustomerNames()
        var localCustomers = repository.getAllCustomersList()
        val allLocalReadings = repository.getAllReadingsList()
        var newlySyncedFromColleague = 0
        var lastColleagueName = ""

        val affectedCustomerIds = mutableSetOf<Long>()

        for (cr in cloudReadings) {
            if (cr.customerName.trim().lowercase() in deletedNames) continue
            var customer = localCustomers.find {
                isMatchingCustomer(it, cr.customerName, cr.customerMeterNumber)
            }
            if (customer == null) {
                val newCustId = repository.insertCustomer(
                    Customer(
                        name = cr.customerName.trim(),
                        address = "",
                        meterNumber = cr.customerMeterNumber.trim()
                    )
                )
                localCustomers = repository.getAllCustomersList()
                customer = localCustomers.find { it.id == newCustId }
            }
            val targetCustomer = customer ?: continue

            val alreadyExists = allLocalReadings.any { lr ->
                lr.customerId == targetCustomer.id &&
                    (lr.timestamp == cr.readingTimestamp ||
                        (lr.readingDate == cr.readingDate && kotlin.math.abs(lr.kwh - cr.kwh) < 0.01))
            }

            if (!alreadyExists) {
                repository.insertReading(
                    MeterReading(
                        customerId = targetCustomer.id,
                        readingDate = cr.readingDate,
                        readingTime = cr.readingTime,
                        timestamp = cr.readingTimestamp,
                        kwh = cr.kwh,
                        kvarh = cr.kvarh,
                        kvarhLead = cr.kvarhLead,
                        kvah = cr.kvah,
                        powerFactor = cr.powerFactor,
                        isPfAutoCalculated = cr.isPfAutoCalculated,
                        previousKwh = cr.previousKwh.takeIf { it > 0.0 },
                        unitsConsumed = cr.unitsConsumed.takeIf { it > 0.0 },
                        remarks = cr.remarks
                    )
                )
                affectedCustomerIds.add(targetCustomer.id)
                newlySyncedFromColleague++
            } else {
                val existingLocal = allLocalReadings.find { lr ->
                    lr.customerId == targetCustomer.id &&
                        (lr.timestamp == cr.readingTimestamp ||
                            (lr.readingDate == cr.readingDate && kotlin.math.abs(lr.kwh - cr.kwh) < 0.01))
                }
                if (existingLocal != null && kotlin.math.abs(existingLocal.kvarhLead - cr.kvarhLead) >= 0.01 && cr.kvarhLead > 0.0) {
                    repository.updateReading(existingLocal.copy(kvarhLead = cr.kvarhLead))
                    affectedCustomerIds.add(targetCustomer.id)
                }
            }
        }

        for (cid in affectedCustomerIds) {
            recalculateCustomerReadingsMetrics(cid)
        }

        if (newlySyncedFromColleague > 0) {
            refreshDbStats()
        }
    }

    private suspend fun pushAllLocalRecordsToWorkspace(
        workspace: TeamWorkspace,
        authorName: String
    ) {
        val syncRepo = teamSyncRepository ?: return
        val customers = repository.getAllCustomersList()
        val readings = repository.getAllReadingsList()
        val customerMap = customers.associateBy { it.id }

        for (cust in customers) {
            syncRepo.pushCustomerToCloud(workspace, cust, authorName)
        }
        for (read in readings) {
            val cust = customerMap[read.customerId] ?: continue
            syncRepo.pushReadingToCloud(workspace, cust, read, authorName)
        }
    }

    fun openTeamSyncDialog() {
        _uiState.update { it.copy(showTeamSyncDialog = true) }
    }

    fun closeTeamSyncDialog() {
        _uiState.update { it.copy(showTeamSyncDialog = false) }
    }

    fun loadBranding(context: Context) {
        val cfg = AppBrandingManager(context).getBranding()
        _uiState.update { it.copy(brandingConfig = cfg) }
    }

    fun openBrandingDialog() {
        _uiState.update { it.copy(showBrandingDialog = true) }
    }

    fun closeBrandingDialog() {
        _uiState.update { it.copy(showBrandingDialog = false) }
    }

    fun updateAppBranding(
        context: Context,
        appName: String,
        customSubtitle: String,
        iconStyle: AppIconStyle,
        visualTheme: AppVisualTheme = _uiState.value.brandingConfig.visualTheme
    ) {
        val saved = AppBrandingManager(context).saveBranding(appName, customSubtitle, iconStyle, visualTheme)
        _uiState.update {
            it.copy(
                brandingConfig = saved,
                showBrandingDialog = false,
                statusMessage = "अॅपचा लूक '${saved.visualTheme.labelMr}', नाव '${saved.appName}' आणि आयकॉन अपडेट झाला!"
            )
        }
    }

    fun selectVisualTheme(context: Context, visualTheme: AppVisualTheme) {
        val current = _uiState.value.brandingConfig
        val saved = AppBrandingManager(context).saveBranding(
            appName = current.appName,
            customSubtitle = current.customSubtitle,
            iconStyle = current.iconStyle,
            visualTheme = visualTheme
        )
        _uiState.update {
            it.copy(
                brandingConfig = saved,
                statusMessage = "अॅपचा लूक '${visualTheme.labelMr}' लागू केला!"
            )
        }
    }

    fun toggleDarkMode(context: Context) {
        val current = _uiState.value.brandingConfig
        val nextTheme = if (current.visualTheme.isDark) {
            AppVisualTheme.EMERALD_ENERGY
        } else {
            AppVisualTheme.CYBER_DARK
        }
        selectVisualTheme(context, nextTheme)
    }

    // --- GOOGLE SHEET CUSTOMER-WISE TAB SYNC ---

    fun initializeSheetSyncAndImportBundled(context: Context) {
        val cfg = GoogleSheetSyncHelper.getConfig(context)
        _uiState.update { it.copy(sheetSyncConfig = cfg) }

        viewModelScope.launch {
            normalizeExistingReadingsAutoPfAndRemarks()
        }

        // Automatically sync user's linked Google Sheet when opening the app so new entries appear immediately
        if (cfg.sheetUrl.isNotBlank() && cfg.autoSyncOnOpen) {
            syncGoogleSheetFromUrl(
                context = context,
                sheetUrl = cfg.sheetUrl,
                tabNamesCsv = cfg.tabNamesCsv,
                isSilentAutoSync = true
            )
        }
    }

    private suspend fun recalculateCustomerReadingsMetrics(customerId: Long) {
        val readings = repository.getReadingsForCustomerList(customerId)
            .sortedWith(compareBy<MeterReading> { it.timestamp }.thenBy { it.id })
        var prev: MeterReading? = null
        for (r in readings) {
            val expectedPrevKwh = prev?.kwh
            val expectedUnits = if (prev != null && r.kwh >= prev.kwh) {
                kotlin.math.round((r.kwh - prev.kwh) * 100.0) / 100.0
            } else null

            val expectedPf = if (r.isPfAutoCalculated) {
                PowerFactorCalculator.calculatePeriodPf(
                    kwh = r.kwh,
                    kvarhLag = r.kvarh,
                    kvarhLead = r.kvarhLead,
                    kvah = r.kvah,
                    prevKwh = prev?.kwh,
                    prevKvarhLag = prev?.kvarh,
                    prevKvarhLead = prev?.kvarhLead,
                    prevKvah = prev?.kvah
                )
            } else {
                r.powerFactor
            }

            val cleanedRemarks = r.remarks
                .replace(Regex("\\s*\\(Lead\\s+\\d+\\.\\d+\\)"), "")
                .replace(Regex("\\s*\\(\\d+\\.\\d+\\)"), "")
                .trim()

            val prevChanged = (r.previousKwh == null) != (expectedPrevKwh == null) ||
                (r.previousKwh != null && expectedPrevKwh != null && kotlin.math.abs(r.previousKwh - expectedPrevKwh) >= 0.01)
            val unitsChanged = (r.unitsConsumed == null) != (expectedUnits == null) ||
                (r.unitsConsumed != null && expectedUnits != null && kotlin.math.abs(r.unitsConsumed - expectedUnits) >= 0.01)
            val pfChanged = r.isPfAutoCalculated && kotlin.math.abs(r.powerFactor - expectedPf) >= 0.001
            val remarksChanged = cleanedRemarks != r.remarks

            val updated = if (prevChanged || unitsChanged || pfChanged || remarksChanged) {
                val copy = r.copy(
                    previousKwh = expectedPrevKwh,
                    unitsConsumed = expectedUnits,
                    powerFactor = expectedPf,
                    remarks = cleanedRemarks
                )
                repository.updateReading(copy)
                copy
            } else {
                r
            }
            prev = updated
        }
    }

    private suspend fun normalizeExistingReadingsAutoPfAndRemarks() {
        val allReadings = repository.getAllReadingsList()
        val customerIds = allReadings.map { it.customerId }.distinct()
        for (cid in customerIds) {
            recalculateCustomerReadingsMetrics(cid)
        }
    }

    fun openGoogleSheetSyncDialog() {
        _uiState.update { it.copy(showGoogleSheetSyncDialog = true) }
    }

    fun closeGoogleSheetSyncDialog() {
        _uiState.update { it.copy(showGoogleSheetSyncDialog = false) }
    }

    fun syncSavedGoogleSheetNow(context: Context) {
        val cfg = _uiState.value.sheetSyncConfig
        if (cfg.sheetUrl.isBlank()) {
            openGoogleSheetSyncDialog()
        } else {
            syncGoogleSheetFromUrl(
                context = context,
                sheetUrl = cfg.sheetUrl,
                tabNamesCsv = cfg.tabNamesCsv,
                isSilentAutoSync = false
            )
        }
    }

    fun syncGoogleSheetFromUrl(
        context: Context,
        sheetUrl: String,
        tabNamesCsv: String,
        isSilentAutoSync: Boolean = false
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSheetSyncing = true) }
            try {
                val result = GoogleSheetSyncHelper.fetchAndParseFromSheetUrl(sheetUrl, tabNamesCsv)
                val (custCount, readCount) = mergeSheetTabsIntoLocalDb(
                    tabs = result.tabs,
                    selectImportedCustomer = _uiState.value.selectedCustomer == null || !isSilentAutoSync,
                    respectDeletedBlocklist = isSilentAutoSync
                )
                val totalSheetRows = result.tabs.sumOf { it.readings.size }
                val latestSheetEntry = result.tabs.flatMap { it.readings }.maxByOrNull { it.timestamp }
                val latestDateLabel = latestSheetEntry?.readingDate ?: "-"
                val updatedCfg = GoogleSheetSyncHelper.saveConfig(
                    context = context,
                    sheetUrl = sheetUrl,
                    tabNamesCsv = tabNamesCsv,
                    tabsCount = result.tabs.size,
                    readingsCount = totalSheetRows
                )
                val msg = when {
                    isSilentAutoSync && readCount == 0 && custCount == 0 -> null
                    readCount == 0 && custCount == 0 -> {
                        "शीट सिंक पूर्ण (${result.tabs.size} टॅब, $totalSheetRows नोंदी • शेवटची तारीख: $latestDateLabel). कोणतीही नवीन एन्ट्री आढळली नाही — Google Sheet मध्ये नवीन एन्ट्री सेव्ह (✓) असल्याची व 'Anyone with the link' शेअरिंगची खात्री करा."
                    }
                    else -> {
                        "Google Sheet सिंक पूर्ण! ${result.tabs.size} कस्टमर टॅब, $readCount नवीन/अपडेटेड एन्ट्री सिंक झाल्या (एकूण $totalSheetRows नोंदी • शेवटची: $latestDateLabel)."
                    }
                }
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        showGoogleSheetSyncDialog = false,
                        sheetSyncConfig = updatedCfg,
                        statusMessage = msg ?: it.statusMessage
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        statusMessage = if (isSilentAutoSync) it.statusMessage else "Google Sheet सिंक त्रुटी: ${e.message}"
                    )
                }
            }
        }
    }

    fun syncGoogleSheetFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSheetSyncing = true) }
            try {
                val result = GoogleSheetSyncHelper.parsePickedSheetUri(context, uri)
                val (_, readCount) = mergeSheetTabsIntoLocalDb(
                    tabs = result.tabs,
                    selectImportedCustomer = true,
                    respectDeletedBlocklist = false
                )
                val totalSheetRows = result.tabs.sumOf { it.readings.size }
                val existingCfg = _uiState.value.sheetSyncConfig
                val updatedCfg = GoogleSheetSyncHelper.saveConfig(
                    context = context,
                    sheetUrl = existingCfg.sheetUrl,
                    tabNamesCsv = existingCfg.tabNamesCsv,
                    tabsCount = result.tabs.size,
                    readingsCount = totalSheetRows
                )
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        showGoogleSheetSyncDialog = false,
                        sheetSyncConfig = updatedCfg,
                        statusMessage = "शीट फाईल सिंक पूर्ण! ${result.tabs.size} कस्टमर टॅब, $readCount नवीन एन्ट्री जोडल्या."
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        statusMessage = "शीट फाईल त्रुटी: ${e.message}"
                    )
                }
            }
        }
    }

    fun syncBundledTirupatiSheet(context: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSheetSyncing = true) }
            try {
                val result = GoogleSheetSyncHelper.loadBundledSheetTabs(context)
                val (_, readCount) = mergeSheetTabsIntoLocalDb(
                    tabs = result.tabs,
                    selectImportedCustomer = true,
                    respectDeletedBlocklist = false
                )
                GoogleSheetSyncHelper.markBundledSheetImported(context)
                val totalSheetRows = result.tabs.sumOf { it.readings.size }
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        showGoogleSheetSyncDialog = false,
                        statusMessage = "TIRUPATI CRUSHER शीट सिंक पूर्ण! $readCount नवीन एन्ट्री जोडल्या (एकूण $totalSheetRows नोंदी)."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSheetSyncing = false,
                        statusMessage = "शीट सिंक त्रुटी: ${e.message}"
                    )
                }
            }
        }
    }

    private suspend fun mergeSheetTabsIntoLocalDb(
        tabs: List<ParsedSheetTab>,
        selectImportedCustomer: Boolean,
        respectDeletedBlocklist: Boolean = true
    ): Pair<Int, Int> {
        var customersCreated = 0
        var readingsInsertedOrUpdated = 0
        var firstImportedCustomer: Customer? = null

        val activeWs = _uiState.value.activeWorkspace
        val authorName = _uiState.value.currentUserName.ifBlank { "Sheet Sync" }
        val deletedNames = if (respectDeletedBlocklist) driveManager.getDeletedCustomerNames() else emptySet()

        for (tab in tabs) {
            if (respectDeletedBlocklist && tab.customer.name.trim().lowercase() in deletedNames) {
                continue
            }
            if (!respectDeletedBlocklist) {
                driveManager.unmarkCustomerDeleted(tab.customer.name)
            }
            val allLocalCustomers = repository.getAllCustomersList()
            val currentSelBefore = _uiState.value.selectedCustomer
            val existingCustomer = allLocalCustomers.find { local ->
                local.name.trim().equals(tab.customer.name.trim(), ignoreCase = true)
            } ?: if (tabs.size == 1 && tab.customer.name.equals("Sheet Customer", ignoreCase = true)) {
                currentSelBefore ?: allLocalCustomers.singleOrNull()
            } else {
                null
            }

            val targetCustomer = if (existingCustomer != null) {
                existingCustomer
            } else {
                val newId = repository.insertCustomer(tab.customer.copy(id = 0L))
                customersCreated++
                val inserted = tab.customer.copy(id = newId)
                if (activeWs != null && teamSyncRepository != null) {
                    runCatching { teamSyncRepository?.pushCustomerToCloud(activeWs, inserted, authorName) }
                }
                inserted
            }

            if (firstImportedCustomer == null) {
                firstImportedCustomer = targetCustomer
            }

            val existingReadings = repository.getReadingsForCustomerList(targetCustomer.id).toMutableList()
            val matchedLocalIds = mutableSetOf<Long>()
            var lastKnownKwh: Double? = existingReadings.maxByOrNull { it.timestamp }?.kwh

            for (sheetReading in tab.readings.sortedBy { it.timestamp }) {
                val duplicate = existingReadings.find { lr ->
                    lr.id !in matchedLocalIds &&
                        lr.readingDate.equals(sheetReading.readingDate, ignoreCase = true) &&
                        kotlin.math.abs(lr.kwh - sheetReading.kwh) < 0.01
                } ?: existingReadings.find { lr ->
                    lr.id !in matchedLocalIds &&
                        lr.readingDate.equals(sheetReading.readingDate, ignoreCase = true) &&
                        sheetReading.readingTime != "08:30:00 AM" &&
                        lr.readingTime.equals(sheetReading.readingTime, ignoreCase = true) &&
                        tab.readings.none { other ->
                            other !== sheetReading &&
                                other.readingDate.equals(lr.readingDate, ignoreCase = true) &&
                                kotlin.math.abs(other.kwh - lr.kwh) < 0.01
                        }
                }

                if (duplicate != null) {
                    matchedLocalIds.add(duplicate.id)
                    // Check if any value (kWh, kVArh Lag, kVArh Lead, kVAh, PF, isPfAutoCalculated, remarks) was updated on the Google Sheet
                    val hasChanged = kotlin.math.abs(duplicate.kwh - sheetReading.kwh) >= 0.01 ||
                        kotlin.math.abs(duplicate.kvarh - sheetReading.kvarh) >= 0.01 ||
                        kotlin.math.abs(duplicate.kvarhLead - sheetReading.kvarhLead) >= 0.01 ||
                        kotlin.math.abs(duplicate.kvah - sheetReading.kvah) >= 0.01 ||
                        kotlin.math.abs(duplicate.powerFactor - sheetReading.powerFactor) >= 0.001 ||
                        duplicate.isPfAutoCalculated != sheetReading.isPfAutoCalculated ||
                        (sheetReading.remarks.isNotBlank() && duplicate.remarks != sheetReading.remarks)

                    if (hasChanged) {
                        val updated = duplicate.copy(
                            readingTime = sheetReading.readingTime,
                            kwh = sheetReading.kwh,
                            kvarh = sheetReading.kvarh,
                            kvarhLead = sheetReading.kvarhLead,
                            kvah = sheetReading.kvah,
                            powerFactor = sheetReading.powerFactor,
                            isPfAutoCalculated = sheetReading.isPfAutoCalculated,
                            previousKwh = sheetReading.previousKwh ?: duplicate.previousKwh,
                            unitsConsumed = sheetReading.unitsConsumed ?: duplicate.unitsConsumed,
                            remarks = sheetReading.remarks.ifBlank { duplicate.remarks }
                        )
                        repository.updateReading(updated)
                        readingsInsertedOrUpdated++
                    }
                    lastKnownKwh = maxOf(lastKnownKwh ?: sheetReading.kwh, sheetReading.kwh)
                    continue
                }

                val prevKwh = sheetReading.previousKwh ?: lastKnownKwh
                val units = sheetReading.unitsConsumed ?: if (prevKwh != null && sheetReading.kwh >= prevKwh) {
                    ((sheetReading.kwh - prevKwh) * 100.0).toInt() / 100.0
                } else null

                val toInsert = sheetReading.copy(
                    id = 0L,
                    customerId = targetCustomer.id,
                    previousKwh = prevKwh,
                    unitsConsumed = units
                )
                val newReadId = repository.insertReading(toInsert)
                matchedLocalIds.add(newReadId)
                existingReadings.add(toInsert.copy(id = newReadId))
                readingsInsertedOrUpdated++
                lastKnownKwh = toInsert.kwh

                if (activeWs != null && teamSyncRepository != null) {
                    runCatching {
                        teamSyncRepository?.pushReadingToCloud(
                            activeWs,
                            targetCustomer,
                            toInsert.copy(id = newReadId),
                            authorName
                        )
                    }
                }
            }
            recalculateCustomerReadingsMetrics(targetCustomer.id)
        }

        val currentSel = _uiState.value.selectedCustomer
        val updatedCustomers = repository.getAllCustomersList()
        val currentStillExists = currentSel != null && updatedCustomers.any { it.id == currentSel.id }
        if (selectImportedCustomer && firstImportedCustomer != null && (!currentStillExists || customersCreated > 0)) {
            selectCustomer(firstImportedCustomer)
            _uiState.update { it.copy(currentTab = 0) }
        } else if (currentStillExists && currentSel != null) {
            observeReadingsForCustomer(currentSel.id)
        } else if (firstImportedCustomer != null) {
            selectCustomer(firstImportedCustomer)
        }
        refreshDbStats()
        return Pair(customersCreated, readingsInsertedOrUpdated)
    }

    fun joinColleagueWorkspace(inviteCode: String, colleagueName: String) {
        val syncRepo = teamSyncRepository
        if (syncRepo == null) {
            _uiState.update {
                it.copy(statusMessage = "सहकारी लाईव्ह सिंकसाठी कृपया आधी Google खात्याने लॉगिन करा (Sign in with Google)")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTeamSyncLoading = true,
                    currentUserName = colleagueName.ifBlank { it.currentUserName }
                )
            }
            val result = syncRepo.joinWorkspaceByCode(inviteCode, colleagueName)
            result.onSuccess { joinedWs ->
                pushAllLocalRecordsToWorkspace(joinedWs, colleagueName)
                syncRepo.propagateWorkspaceMembersToExistingRecords(joinedWs)
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        activeWorkspace = joinedWs,
                        statusMessage = "टीम '${joinedWs.inviteCode}' सोबत जोडले गेले! सहकाऱ्यांच्या एन्ट्री आता लाईव्ह सिंक होतील."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        statusMessage = "टीम जॉईन त्रुटी: ${err.cause?.message ?: err.message}"
                    )
                }
            }
        }
    }

    fun createCustomTeamWorkspace(customCode: String, teamName: String, userName: String) {
        val syncRepo = teamSyncRepository
        if (syncRepo == null) {
            _uiState.update {
                it.copy(statusMessage = "नवीन टीम कोड तयार करण्यासाठी आधी Google खात्याने लॉगिन करा (Sign in with Google)")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTeamSyncLoading = true,
                    currentUserName = userName.ifBlank { it.currentUserName }
                )
            }
            val result = syncRepo.createOrGetWorkspace(
                inviteCode = customCode,
                teamName = teamName,
                userDisplayName = userName
            )
            result.onSuccess { ws ->
                pushAllLocalRecordsToWorkspace(ws, userName)
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        activeWorkspace = ws,
                        statusMessage = "नवीन टीम कोड '${ws.inviteCode}' तयार झाला! सहकाऱ्याला हा कोड शेअर करा."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        statusMessage = "टीम तयार करताना त्रुटी: ${err.cause?.message ?: err.message}"
                    )
                }
            }
        }
    }

    fun syncAllToColleagueCloudNow() {
        val syncRepo = teamSyncRepository
        if (syncRepo == null) {
            _uiState.update {
                it.copy(statusMessage = "क्लाउड सिंकसाठी कृपया आधी Google खात्याने लॉगिन करा (Sign in with Google)")
            }
            return
        }
        val ws = _uiState.value.activeWorkspace ?: return
        val author = _uiState.value.currentUserName.ifBlank { "Team Member" }
        viewModelScope.launch {
            _uiState.update { it.copy(isTeamSyncLoading = true) }
            try {
                syncRepo.propagateWorkspaceMembersToExistingRecords(ws)
                pushAllLocalRecordsToWorkspace(ws, author)
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        statusMessage = "सर्व ग्राहक व मीटर रीडिंग्स क्लाउडवर सिंक झाले! (Cloud Sync Complete)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isTeamSyncLoading = false,
                        statusMessage = "क्लाउड सिंक त्रुटी: ${e.message}"
                    )
                }
            }
        }
    }

    fun setCurrentTab(tab: Int) {
        _uiState.update { it.copy(currentTab = tab) }
        if (tab == 2 || tab == 3) {
            refreshDbStats()
            refreshDriveConfig()
        }
    }

    fun refreshDriveConfig() {
        val config = driveManager.getConfig()
        val snapshots = driveManager.getAvailableDriveSnapshots()
        _uiState.update {
            it.copy(
                driveConfig = config,
                driveSnapshots = snapshots
            )
        }
    }

    fun updateDriveConfig(
        enabled: Boolean,
        frequency: DriveBackupFrequency,
        wifiOnly: Boolean,
        includePdf: Boolean,
        email: String = "vaibhavghag1990@gmail.com"
    ) {
        driveManager.updateConfig(enabled, frequency, wifiOnly, includePdf, email)
        refreshDriveConfig()
        _uiState.update {
            it.copy(
                statusMessage = if (enabled) "Google Drive ऑटो बॅकअप सुरू आहे (Drive Auto Backup Enabled)"
                else "Google Drive ऑटो बॅकअप बंद करण्यात आला"
            )
        }
    }

    fun syncGoogleDriveNow(context: Context, openExternalDriveApp: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDriveSyncing = true) }
            try {
                val customers = repository.getAllCustomersList()
                val readings = repository.getAllReadingsList()
                if (customers.isEmpty() && readings.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isDriveSyncing = false,
                            statusMessage = "Google Drive वर बॅकअपसाठी कोणताही डेटा उपलब्ध नाही"
                        )
                    }
                    return@launch
                }

                val snapshot = driveManager.createCloudBackupSnapshot(
                    context = context,
                    customers = customers,
                    readings = readings,
                    triggerType = "Manual Google Drive Backup"
                )
                if (openExternalDriveApp) {
                    driveManager.uploadToGoogleDrive(
                        context = context,
                        file = File(snapshot.filePath),
                        title = "MeterRead Pro - Google Drive Backup"
                    )
                }
                refreshDriveConfig()
                _uiState.update {
                    it.copy(
                        isDriveSyncing = false,
                        statusMessage = "Google Drive बॅकअप यशस्वी! (${snapshot.customerCount} ग्राहक, ${snapshot.readingCount} रीडिंग्स क्लाउडवर सुरक्षित)"
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update {
                    it.copy(
                        isDriveSyncing = false,
                        statusMessage = "Drive Sync Error: ${e.message}"
                    )
                }
            }
        }
    }

    fun uploadLatestBackupToDriveApp(context: Context, asExcel: Boolean = false) {
        viewModelScope.launch {
            try {
                val customers = repository.getAllCustomersList()
                val readings = repository.getAllReadingsList()
                if (customers.isEmpty() && readings.isEmpty()) {
                    _uiState.update {
                        it.copy(statusMessage = "Google Drive वर अपलोड करण्यासाठी डेटा नाही")
                    }
                    return@launch
                }
                val snapshot = driveManager.createCloudBackupSnapshot(
                    context = context,
                    customers = customers,
                    readings = readings,
                    triggerType = if (asExcel) "Drive App Excel Upload" else "Drive App JSON Upload"
                )
                refreshDriveConfig()
                if (asExcel && snapshot.excelFilePath != null) {
                    driveManager.uploadToGoogleDrive(
                        context = context,
                        file = File(snapshot.excelFilePath),
                        title = "MeterRead Pro - Excel Backup",
                        mimeType = "text/comma-separated-values"
                    )
                } else {
                    driveManager.uploadToGoogleDrive(
                        context = context,
                        file = File(snapshot.filePath),
                        title = "MeterRead Pro - JSON Backup",
                        mimeType = "application/json"
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update { it.copy(statusMessage = "Upload Error: ${e.message}") }
            }
        }
    }

    fun openDriveRestoreDialog() {
        refreshDriveConfig()
        _uiState.update { it.copy(showDriveRestoreDialog = true) }
    }

    fun closeDriveRestoreDialog() {
        _uiState.update { it.copy(showDriveRestoreDialog = false) }
    }

    fun restoreFromDriveSnapshot(snapshot: DriveBackupSnapshot) {
        viewModelScope.launch {
            try {
                val parsed = driveManager.readSnapshotData(snapshot)
                _uiState.update {
                    it.copy(
                        showDriveRestoreDialog = false,
                        pendingRestoreData = parsed,
                        showRestoreConfirmDialog = true
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update {
                    it.copy(statusMessage = "Google Drive रिस्टोर त्रुटी (Restore Error): ${e.message}")
                }
            }
        }
    }

    fun restoreLatestFromGoogleDrive() {
        viewModelScope.launch {
            try {
                val parsed = driveManager.getLatestSnapshotData()
                if (parsed == null) {
                    _uiState.update {
                        it.copy(
                            statusMessage = "Google Drive वर कोणताही बॅकअप सापडला नाही. आधी 'बॅकअप करा' वर क्लिक करा किंवा फाईल निवडा."
                        )
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        showDriveRestoreDialog = false,
                        pendingRestoreData = parsed,
                        showRestoreConfirmDialog = true
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update {
                    it.copy(statusMessage = "Google Drive Restore Error: ${e.message}")
                }
            }
        }
    }

    fun deleteDriveSnapshot(snapshot: DriveBackupSnapshot) {
        viewModelScope.launch {
            driveManager.deleteSnapshot(snapshot)
            refreshDriveConfig()
            _uiState.update {
                it.copy(statusMessage = "Google Drive बॅकअप नोंद हटवली (${snapshot.formattedDate})")
            }
        }
    }

    fun shareDriveSnapshotToApp(context: Context, snapshot: DriveBackupSnapshot, asExcel: Boolean = false) {
        val targetFile = if (asExcel && snapshot.excelFilePath != null) {
            File(snapshot.excelFilePath)
        } else {
            File(snapshot.filePath)
        }
        val mime = if (asExcel && snapshot.excelFilePath != null) "text/comma-separated-values" else "application/json"
        driveManager.uploadToGoogleDrive(
            context = context,
            file = targetFile,
            title = "MeterRead Pro Backup - ${snapshot.formattedDate}",
            mimeType = mime
        )
    }

    fun refreshDbStats() {
        viewModelScope.launch {
            val stats = repository.getTotalStats()
            _uiState.update { it.copy(dbStats = stats) }
        }
    }

    fun selectCustomer(customer: Customer) {
        _uiState.update { it.copy(selectedCustomer = customer, showCustomerListDialog = false) }
        observeReadingsForCustomer(customer.id)
    }

    private fun observeReadingsForCustomer(customerId: Long) {
        readingsJob?.cancel()
        readingsJob = viewModelScope.launch {
            repository.getReadingsForCustomer(customerId).collectLatest { readingList ->
                _uiState.update {
                    it.copy(
                        readings = readingList,
                        latestReading = readingList.firstOrNull()
                    )
                }
                refreshDbStats()
            }
        }
    }

    fun setDateFilter(filter: DateFilter) {
        _uiState.update { it.copy(dateFilter = filter) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleLanguage() {
        val nextMarathi = !_uiState.value.isHindi
        driveManager.setMarathiLanguage(nextMarathi)
        _uiState.update { it.copy(isHindi = nextMarathi) }
    }

    // Input Screen & Dialog controls
    fun openInputScreen(reading: MeterReading? = null) {
        _uiState.update {
            it.copy(
                isInputScreenOpen = true,
                showAddReadingDialog = false,
                readingToEdit = reading
            )
        }
    }

    fun closeInputScreen() {
        _uiState.update {
            it.copy(
                isInputScreenOpen = false,
                readingToEdit = null
            )
        }
    }

    fun openAddReadingDialog(reading: MeterReading? = null) {
        openInputScreen(reading)
    }

    fun closeAddReadingDialog() {
        closeInputScreen()
    }

    fun openCustomerDialog(customer: Customer? = null) {
        _uiState.update {
            it.copy(
                showCustomerDialog = true,
                customerToEdit = customer
            )
        }
    }

    fun closeCustomerDialog() {
        _uiState.update {
            it.copy(
                showCustomerDialog = false,
                customerToEdit = null
            )
        }
    }

    fun openCustomerListDialog() {
        _uiState.update { it.copy(showCustomerListDialog = true) }
    }

    fun closeCustomerListDialog() {
        _uiState.update { it.copy(showCustomerListDialog = false) }
    }

    fun openExportDialog() {
        _uiState.update { it.copy(showExportDialog = true) }
    }

    fun closeExportDialog() {
        _uiState.update { it.copy(showExportDialog = false) }
    }

    fun openPfGuideDialog() {
        _uiState.update { it.copy(showPfGuideDialog = true) }
    }

    fun closePfGuideDialog() {
        _uiState.update { it.copy(showPfGuideDialog = false) }
    }

    fun openKvarCalculator(reading: MeterReading? = null) {
        _uiState.update {
            it.copy(
                showKvarCalculatorDialog = true,
                kvarSelectedReading = reading ?: it.latestReading
            )
        }
    }

    fun closeKvarCalculator() {
        _uiState.update {
            it.copy(
                showKvarCalculatorDialog = false,
                kvarSelectedReading = null
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    // Customer operations
    fun saveCustomer(
        name: String,
        address: String,
        meterNumber: String,
        consumerNumber: String,
        phoneNumber: String,
        connectionType: String,
        sanctionedLoad: String,
        existingId: Long = 0
    ) {
        viewModelScope.launch {
            val customer = Customer(
                id = existingId,
                name = name.trim(),
                address = address.trim(),
                meterNumber = meterNumber.trim(),
                consumerNumber = consumerNumber.trim(),
                phoneNumber = phoneNumber.trim(),
                connectionType = connectionType,
                sanctionedLoad = sanctionedLoad.trim()
            )

            driveManager.unmarkCustomerDeleted(customer.name)

            val isMr = _uiState.value.isHindi
            val savedCustomer = if (existingId == 0L) {
                val newId = repository.insertCustomer(customer)
                val inserted = customer.copy(id = newId)
                selectCustomer(inserted)
                _uiState.update {
                    it.copy(statusMessage = if (isMr) "ग्राहक यशस्वीरित्या जतन केला" else "Customer saved successfully")
                }
                inserted
            } else {
                repository.updateCustomer(customer)
                _uiState.update {
                    it.copy(statusMessage = if (isMr) "ग्राहकाची माहिती अपडेट केली" else "Customer profile updated")
                }
                customer
            }
            closeCustomerDialog()
            refreshDbStats()

            // Push to Colleague Team Workspace in Cloud Firestore
            val activeWs = _uiState.value.activeWorkspace
            val authorName = _uiState.value.currentUserName.ifBlank { "Team Member" }
            if (activeWs != null && teamSyncRepository != null) {
                teamSyncRepository.pushCustomerToCloud(activeWs, savedCustomer, authorName)
            }

            // Auto-backup to Google Drive after customer update if enabled
            val cfg = _uiState.value.driveConfig
            if (cfg.isAutoBackupEnabled) {
                val allCusts = repository.getAllCustomersList()
                val allReads = repository.getAllReadingsList()
                driveManager.createAutoCloudSnapshot(
                    customers = allCusts,
                    readings = allReads,
                    triggerType = "Auto Sync (Customer Saved)"
                )
                refreshDriveConfig()
            }
        }
    }

    fun deleteCustomer(customer: Customer) {
        viewModelScope.launch {
            driveManager.markCustomerDeleted(customer.name)
            repository.deleteCustomer(customer)
            runCatching {
                teamSyncRepository?.deleteCustomerFromCloud(customer.name, customer.meterNumber)
            }
            _uiState.update { it.copy(statusMessage = "ग्राहक कायमचा काढून टाकला (Customer Permanently Deleted)") }
            refreshDbStats()
        }
    }

    fun clearAllCustomersAndReadings() {
        viewModelScope.launch {
            readingsJob?.cancel()
            val existingCustomers = repository.getAllCustomersList()
            for (c in existingCustomers) {
                driveManager.markCustomerDeleted(c.name)
            }
            repository.clearAllData()
            runCatching {
                teamSyncRepository?.clearAllUserCloudData()
            }
            _uiState.update {
                it.copy(
                    customers = emptyList(),
                    selectedCustomer = null,
                    readings = emptyList(),
                    latestReading = null,
                    statusMessage = "सर्व ग्राहक व मीटर रीडिंग डेटा कायमचा क्लीन केला! (All Data Cleared)"
                )
            }
            refreshDbStats()
        }
    }

    // Reading operations
    fun saveReading(
        readingDate: String,
        readingTime: String,
        timestamp: Long,
        kwh: Double,
        kvarh: Double,
        kvarhLead: Double = 0.0,
        kvah: Double,
        powerFactor: Double,
        isPfAutoCalculated: Boolean,
        remarks: String,
        existingId: Long = 0
    ) {
        val currentCustomer = _uiState.value.selectedCustomer ?: return

        viewModelScope.launch {
            val existingList = repository.getReadingsForCustomerList(currentCustomer.id)
                .filter { it.id != existingId }
                .sortedWith(compareBy<MeterReading> { it.timestamp }.thenBy { it.id })
            val prevReading = existingList.lastOrNull { it.timestamp <= timestamp }
                ?: if (existingId == 0L) existingList.lastOrNull() else null

            val prevKwh = prevReading?.kwh
            val consumed = if (prevKwh != null && kwh >= prevKwh) {
                kotlin.math.round((kwh - prevKwh) * 100.0) / 100.0
            } else null

            val effectivePf = if (isPfAutoCalculated) {
                PowerFactorCalculator.calculatePeriodPf(
                    kwh = kwh,
                    kvarhLag = kvarh,
                    kvarhLead = kvarhLead,
                    kvah = kvah,
                    prevKwh = prevReading?.kwh,
                    prevKvarhLag = prevReading?.kvarh,
                    prevKvarhLead = prevReading?.kvarhLead,
                    prevKvah = prevReading?.kvah
                )
            } else {
                powerFactor.coerceIn(0.0, 1.0)
            }

            val reading = MeterReading(
                id = existingId,
                customerId = currentCustomer.id,
                readingDate = readingDate,
                readingTime = readingTime,
                timestamp = timestamp,
                kwh = kwh,
                kvarh = kvarh,
                kvarhLead = kvarhLead,
                kvah = kvah,
                powerFactor = effectivePf,
                isPfAutoCalculated = isPfAutoCalculated,
                previousKwh = prevKwh,
                unitsConsumed = consumed,
                remarks = remarks.trim()
            )

            val savedReading = if (existingId == 0L) {
                val newId = repository.insertReading(reading)
                reading.copy(id = newId)
            } else {
                repository.updateReading(reading)
                reading
            }
            recalculateCustomerReadingsMetrics(currentCustomer.id)
            closeAddReadingDialog()
            refreshDbStats()

            // Push to Colleague Team Workspace in Cloud Firestore
            val activeWs = _uiState.value.activeWorkspace
            val authorName = _uiState.value.currentUserName.ifBlank { "Team Member" }
            if (activeWs != null && teamSyncRepository != null) {
                teamSyncRepository.pushCustomerToCloud(activeWs, currentCustomer, authorName)
                teamSyncRepository.pushReadingToCloud(activeWs, currentCustomer, savedReading, authorName)
            }

            // Auto-sync to Google Drive if configured
            val cfg = _uiState.value.driveConfig
            if (cfg.isAutoBackupEnabled && cfg.frequency != DriveBackupFrequency.MANUAL) {
                val allCusts = repository.getAllCustomersList()
                val allReads = repository.getAllReadingsList()
                driveManager.createAutoCloudSnapshot(
                    customers = allCusts,
                    readings = allReads,
                    triggerType = "Auto Sync (Reading Logged)"
                )
                refreshDriveConfig()
                _uiState.update {
                    it.copy(
                        statusMessage = if (existingId == 0L)
                            "रीडिंग जतन केली आणि क्लाउडवर सिंक झाली!"
                        else
                            "रीडिंग अपडेट केली आणि क्लाउडवर सिंक झाली!"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        statusMessage = if (existingId == 0L)
                            "मीटर रीडिंग जतन व क्लाउडवर सिंक झाली (Reading Saved)"
                        else
                            "रीडिंग अपडेट केली (Reading Updated)"
                    )
                }
            }
        }
    }

    fun deleteReading(reading: MeterReading) {
        viewModelScope.launch {
            val custName = _uiState.value.customers.find { it.id == reading.customerId }?.name
                ?: _uiState.value.selectedCustomer?.name
                ?: ""
            repository.deleteReading(reading)
            recalculateCustomerReadingsMetrics(reading.customerId)
            runCatching {
                teamSyncRepository?.deleteReadingFromCloud(
                    customerName = custName,
                    readingDate = reading.readingDate,
                    timestamp = reading.timestamp,
                    kwh = reading.kwh
                )
            }
            _uiState.update { it.copy(statusMessage = "रीडिंग कायमची हटवली (Reading Deleted)") }
            refreshDbStats()
        }
    }

    // Export operations
    fun exportPdf(
        context: Context,
        readingsToExport: List<MeterReading>? = null,
        customRangeLabel: String? = null
    ) {
        val customer = _uiState.value.selectedCustomer ?: return
        val list = readingsToExport ?: getFilteredReadings()
        val isMr = _uiState.value.isHindi
        if (list.isEmpty()) {
            _uiState.update { it.copy(statusMessage = if (isMr) "एक्सपोर्टसाठी कोणतेही रीडिंग उपलब्ध नाही" else "No readings available to export") }
            return
        }

        try {
            val rangeLabel = customRangeLabel ?: when (_uiState.value.dateFilter) {
                DateFilter.ALL -> "All Recorded Entries"
                DateFilter.THIS_MONTH -> "This Month"
                DateFilter.LAST_7_DAYS -> "Last 7 Days"
            }
            val file = PdfReportGenerator.generatePdfReport(context, customer, list, rangeLabel)
            FileShareHelper.shareFile(
                context = context,
                file = file,
                mimeType = "application/pdf",
                title = "Share Meter Reading PDF Report"
            )
            _uiState.update { it.copy(showExportDialog = false, statusMessage = if (isMr) "PDF रिपोर्ट तयार झाला" else "PDF report generated") }
        } catch (e: Exception) {
            e.printStackTrace()
            _uiState.update { it.copy(statusMessage = "PDF Export Error: ${e.message}") }
        }
    }

    fun exportExcel(
        context: Context,
        readingsToExport: List<MeterReading>? = null,
        customRangeLabel: String? = null
    ) {
        val customer = _uiState.value.selectedCustomer ?: return
        val list = readingsToExport ?: getFilteredReadings()
        val isMr = _uiState.value.isHindi
        if (list.isEmpty()) {
            _uiState.update { it.copy(statusMessage = if (isMr) "एक्सपोर्टसाठी कोणतेही रीडिंग उपलब्ध नाही" else "No readings available to export") }
            return
        }

        try {
            val rangeLabel = customRangeLabel ?: when (_uiState.value.dateFilter) {
                DateFilter.ALL -> "All Recorded Entries"
                DateFilter.THIS_MONTH -> "This Month"
                DateFilter.LAST_7_DAYS -> "Last 7 Days"
            }
            val file = ExcelExportGenerator.generateExcelCsv(context, customer, list, rangeLabel)
            FileShareHelper.shareFile(
                context = context,
                file = file,
                mimeType = "text/csv",
                title = "Share Meter Reading Excel (CSV)"
            )
            _uiState.update { it.copy(showExportDialog = false, statusMessage = if (isMr) "Excel/CSV रिपोर्ट तयार झाला" else "Excel/CSV report generated") }
        } catch (e: Exception) {
            e.printStackTrace()
            _uiState.update { it.copy(statusMessage = "Excel Export Error: ${e.message}") }
        }
    }

    // --- FULL DATABASE BACKUP & RESTORE ---

    fun exportFullBackup(context: Context) {
        viewModelScope.launch {
            val isMr = _uiState.value.isHindi
            try {
                val customers = repository.getAllCustomersList()
                val readings = repository.getAllReadingsList()
                if (customers.isEmpty() && readings.isEmpty()) {
                    _uiState.update { it.copy(statusMessage = if (isMr) "बॅकअपसाठी कोणताही डेटा नाही" else "No data available to backup") }
                    return@launch
                }

                val json = BackupRestoreHelper.createBackupJson(customers, readings)
                val file = BackupRestoreHelper.createBackupFile(context, json)

                FileShareHelper.shareFile(
                    context = context,
                    file = file,
                    mimeType = "application/json",
                    title = "Share MeterRead Full Backup (JSON)"
                )
                _uiState.update { it.copy(statusMessage = if (isMr) "संपूर्ण JSON बॅकअप फाइल तयार आहे" else "Full JSON backup created") }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update { it.copy(statusMessage = "Backup Failed: ${e.message}") }
            }
        }
    }

    fun exportExcelFullBackup(context: Context) {
        viewModelScope.launch {
            val isMr = _uiState.value.isHindi
            try {
                val customers = repository.getAllCustomersList()
                val readings = repository.getAllReadingsList()
                if (customers.isEmpty() && readings.isEmpty()) {
                    _uiState.update { it.copy(statusMessage = if (isMr) "बॅकअपसाठी कोणताही डेटा नाही" else "No data available to export") }
                    return@launch
                }

                val excelFile = ExcelBackupRestoreHelper.exportFullDatabaseToExcel(context, customers, readings)
                FileShareHelper.shareFile(
                    context = context,
                    file = excelFile,
                    mimeType = "text/comma-separated-values",
                    title = "Share MeterRead Full Database Excel Sheet"
                )
                _uiState.update { it.copy(statusMessage = if (isMr) "Excel बॅकअप फाइल यशस्वीरित्या तयार झाली" else "Excel backup created successfully") }
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update { it.copy(statusMessage = "Excel Export Error: ${e.message}") }
            }
        }
    }

    fun handlePickedBackupUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val fileContent = BackupRestoreHelper.readTextFromUri(context, uri)
                val trimmed = fileContent.trim()
                val parsed: BackupParsedData = if (trimmed.startsWith("{") || trimmed.contains("\"app\":") || trimmed.contains("\"customers\":")) {
                    BackupRestoreHelper.parseBackupJson(fileContent)
                } else {
                    // Try parsing as Excel CSV
                    ExcelBackupRestoreHelper.parseExcelBackup(fileContent)
                }
                _uiState.update {
                    it.copy(
                        pendingRestoreData = parsed,
                        showRestoreConfirmDialog = true
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                // Fallback attempt with Excel parser
                try {
                    val fileContent = BackupRestoreHelper.readTextFromUri(context, uri)
                    val parsed = ExcelBackupRestoreHelper.parseExcelBackup(fileContent)
                    _uiState.update {
                        it.copy(
                            pendingRestoreData = parsed,
                            showRestoreConfirmDialog = true
                        )
                    }
                } catch (e2: Exception) {
                    val isMr = _uiState.value.isHindi
                    _uiState.update {
                        it.copy(statusMessage = if (isMr) "अवैध बॅकअप फाइल: ${e.message ?: e2.message}" else "Invalid backup file: ${e.message ?: e2.message}")
                    }
                }
            }
        }
    }

    fun executeRestore(replaceExisting: Boolean) {
        val parsed = _uiState.value.pendingRestoreData ?: return
        val isMr = _uiState.value.isHindi
        viewModelScope.launch {
            try {
                readingsJob?.cancel()
                val (custCount, readCount) = repository.restoreData(
                    customers = parsed.customers,
                    readings = parsed.readings,
                    replaceExisting = replaceExisting
                )
                val updatedCustomers = repository.getAllCustomersList()
                val prevSelectedName = _uiState.value.selectedCustomer?.name
                val nextSelected = if (replaceExisting) {
                    updatedCustomers.firstOrNull()
                } else {
                    updatedCustomers.firstOrNull {
                        prevSelectedName != null && it.name.trim().equals(prevSelectedName.trim(), ignoreCase = true)
                    } ?: updatedCustomers.firstOrNull()
                }

                _uiState.update {
                    it.copy(
                        customers = updatedCustomers,
                        selectedCustomer = nextSelected,
                        readings = emptyList(),
                        latestReading = null,
                        showRestoreConfirmDialog = false,
                        pendingRestoreData = null,
                        statusMessage = if (isMr) "डेटा यशस्वीरित्या रिस्टोर झाला ($custCount ग्राहक, $readCount रीडिंग)" else "Data restored successfully ($custCount customers, $readCount readings)"
                    )
                }
                if (nextSelected != null) {
                    observeReadingsForCustomer(nextSelected.id)
                }
                refreshDbStats()
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update { it.copy(statusMessage = "Restore Error: ${e.message}") }
            }
        }
    }

    fun dismissRestoreDialog() {
        _uiState.update {
            it.copy(
                showRestoreConfirmDialog = false,
                pendingRestoreData = null
            )
        }
    }

    fun resetDemoData() {
        clearAllCustomersAndReadings()
    }

    fun checkForAppUpdate(context: Context, isManual: Boolean = false) {
        if (_uiState.value.isCheckingUpdate) return
        val now = System.currentTimeMillis()
        if (!isManual && (now - lastAutoUpdateCheckMillis) < 5 * 60 * 1000L) {
            return
        }
        lastAutoUpdateCheckMillis = now
        val appContext = context.applicationContext
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdate = true) }
            val result = AppUpdateChecker.checkLatestRelease(
                context = appContext,
                includeDismissed = isManual
            )
            result.onSuccess { updateInfo ->
                if (updateInfo != null) {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = updateInfo,
                            showUpdateDialog = true
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = null,
                            showUpdateDialog = false,
                            statusMessage = if (isManual) {
                                "तुमचे अ‍ॅप आधीच लेटेस्ट व्हर्जनवर आहे! (App is up to date)"
                            } else {
                                it.statusMessage
                            }
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        statusMessage = if (isManual) {
                            "अपडेट तपासताना त्रुटी: ${err.message ?: "इंटरनेट तपासा"}"
                        } else {
                            it.statusMessage
                        }
                    )
                }
            }
        }
    }

    fun dismissAvailableUpdate(context: Context, rememberDismissal: Boolean = true) {
        val current = _uiState.value.availableUpdate
        if (rememberDismissal && current != null) {
            AppUpdateChecker.dismissUpdate(context.applicationContext, current.updateKey)
        }
        _uiState.update { it.copy(showUpdateDialog = false) }
    }

    fun dismissUpdateBanner(context: Context) {
        val current = _uiState.value.availableUpdate
        if (current != null) {
            AppUpdateChecker.dismissUpdate(context.applicationContext, current.updateKey)
        }
        _uiState.update { it.copy(availableUpdate = null, showUpdateDialog = false) }
    }

    fun openUpdateDialog() {
        if (_uiState.value.availableUpdate != null) {
            _uiState.update { it.copy(showUpdateDialog = true) }
        }
    }

    fun toggleSortOrder() {
        _uiState.update { it.copy(isSortDescending = !it.isSortDescending) }
    }

    fun setSortDescending(descending: Boolean) {
        _uiState.update { it.copy(isSortDescending = descending) }
    }

    fun getFilteredReadings(): List<MeterReading> {
        val list = _uiState.value.readings
        val query = _uiState.value.searchQuery.trim().lowercase()

        val dateFiltered = when (_uiState.value.dateFilter) {
            DateFilter.ALL -> list
            DateFilter.THIS_MONTH -> {
                val cal = Calendar.getInstance()
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                val startOfMonth = cal.timeInMillis
                list.filter { it.timestamp >= startOfMonth }
            }
            DateFilter.LAST_7_DAYS -> {
                val sevenDaysAgo = System.currentTimeMillis() - (7 * 24 * 60 * 60 * 1000L)
                list.filter { it.timestamp >= sevenDaysAgo }
            }
        }

        val filtered = if (query.isEmpty()) {
            dateFiltered
        } else {
            dateFiltered.filter {
                it.readingDate.lowercase().contains(query) ||
                it.remarks.lowercase().contains(query) ||
                it.kwh.toString().contains(query)
            }
        }

        return if (_uiState.value.isSortDescending) {
            filtered.sortedByDescending { it.timestamp }
        } else {
            filtered.sortedBy { it.timestamp }
        }
    }
}

class MeterViewModelFactory(
    private val repository: MeterRepository,
    private val driveManager: GoogleDriveBackupManager,
    private val teamSyncRepository: TeamSyncRepository? = null
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MeterViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MeterViewModel(repository, driveManager, teamSyncRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
