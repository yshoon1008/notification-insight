package com.team8.notificationinsight.ui.settings

import com.team8.notificationinsight.core.model.*

/** 앱 목록(런처에 보이는 앱) 읽기 상태. 실패해도 이미 저장된 중요도는 보여 줄 수 있다. */
sealed interface CatalogState {
    data object Loading : CatalogState
    data class Loaded(val apps: List<AppDescriptor>) : CatalogState
    data object Failed : CatalogState
}

/** 앱 한 줄. installed=false는 앱 목록에는 없지만 중요도가 저장돼 있는 앱(이름 변경·제거 후에도 설정 유지). */
data class AppImportanceRow(
    val packageName: String,
    val label: String,
    val importance: AppImportance,
    val installed: Boolean,
    val saving: Boolean,
)

/** 화면 상태를 만드는 재료. ViewModel이 들고 있고, 화면 상태는 [toUiState]로 계산한다. */
data class AppImportanceSources(
    val rules: LoadState<List<AppRule>> = LoadState.Loading,
    val catalog: CatalogState = CatalogState.Loading,
    /** 저장 요청을 보낸 뒤 저장소에 반영된 값이 오기 전까지 화면에 먼저 보여 줄 값 */
    val overrides: Map<String, AppImportance> = emptyMap(),
    val saving: Set<String> = emptySet(),
    val failedLabel: String? = null,
    /** 판정 기준의 앱 점수. 모르면 null(안내 문구만 일반화). */
    val appPoints: Int? = null,
)

data class AppImportanceUiState(
    val phase: SettingsPhase = SettingsPhase.LOADING,
    val rows: List<AppImportanceRow> = emptyList(),
    val catalogFailed: Boolean = false,
    val failedLabel: String? = null,
    val appPoints: Int? = null,
)

/**
 * APP-01·05: 저장된 값을 읽었을 때만 "보통"을 채운다. 저장소 읽기에 실패하면 줄을 만들지 않고 오류로 둔다.
 * APP-02: 패키지 이름이 키다. 표시명이 같아도 합치지 않는다.
 * 앱 목록에 없는 저장 값도 줄로 남긴다(명세 1.1 7.2 "앱 이름 변경·제거만으로 설정을 지우지 않는다").
 */
fun AppImportanceSources.toUiState(): AppImportanceUiState {
    val stored = when (rules) {
        LoadState.Loading -> return AppImportanceUiState(SettingsPhase.LOADING, appPoints = appPoints)
        is LoadState.Error -> return AppImportanceUiState(SettingsPhase.ERROR, appPoints = appPoints)
        is LoadState.Content -> rules.value.associate { it.packageName to it.importance }
    }
    val apps = when (catalog) {
        CatalogState.Loading -> return AppImportanceUiState(SettingsPhase.LOADING, appPoints = appPoints)
        is CatalogState.Loaded -> catalog.apps
        CatalogState.Failed -> emptyList()
    }
    fun importanceOf(pkg: String) = overrides[pkg] ?: stored[pkg] ?: AppImportance.NORMAL
    val listed = apps.distinctBy { it.packageName }.map { app ->
        AppImportanceRow(app.packageName, app.label ?: app.packageName, importanceOf(app.packageName), true, app.packageName in saving)
    }
    val listedPackages = listed.map { it.packageName }.toSet()
    val missing = (stored.keys + overrides.keys).filter { it !in listedPackages }.distinct().map { pkg ->
        AppImportanceRow(pkg, pkg, importanceOf(pkg), false, pkg in saving)
    }
    return AppImportanceUiState(
        phase = SettingsPhase.CONTENT,
        rows = (listed + missing).sortedWith(compareBy<AppImportanceRow>({ !it.installed }, { it.label.lowercase() }, { it.packageName })),
        catalogFailed = catalog == CatalogState.Failed,
        failedLabel = failedLabel,
        appPoints = appPoints,
    )
}

/** 저장소 값이 새로 오면, 이미 그 값이 된 앱의 임시 표시값은 지운다. 저장 중인 앱은 결과가 올 때까지 둔다. */
fun AppImportanceSources.withRules(load: LoadState<List<AppRule>>): AppImportanceSources {
    if (load !is LoadState.Content) return copy(rules = load)
    val stored = load.value.associate { it.packageName to it.importance }
    val settled = overrides.filter { (pkg, value) -> pkg !in saving && (stored[pkg] ?: AppImportance.NORMAL) == value }.keys
    return copy(rules = load, overrides = overrides - settled)
}

fun AppImportanceSources.withRequest(packageName: String, importance: AppImportance): AppImportanceSources =
    copy(overrides = overrides + (packageName to importance), saving = saving + packageName, failedLabel = null)

/** 성공: 저장 중 표시만 끈다(값은 저장소에서 다시 온다). 실패: 임시 값을 지워 저장된 값으로 되돌린다. */
fun AppImportanceSources.withResult(packageName: String, label: String, succeeded: Boolean): AppImportanceSources {
    val base = copy(saving = saving - packageName)
    if (succeeded) {
        val stored = (rules as? LoadState.Content)?.value?.firstOrNull { it.packageName == packageName }?.importance ?: AppImportance.NORMAL
        return if (stored == overrides[packageName]) base.copy(overrides = overrides - packageName) else base
    }
    return base.copy(overrides = overrides - packageName, failedLabel = label)
}
