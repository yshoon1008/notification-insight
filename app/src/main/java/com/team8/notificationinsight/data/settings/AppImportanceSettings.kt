package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.rules.RuleCommands
import kotlinx.coroutines.flow.*

/** Team app-importance behavior, admitted through the application's shared writer. */
internal class AppImportanceSettings(private val store: AppImportanceStore, private val commands: RuleCommands) {
    internal fun storedRules(uid: String): Flow<List<AppRule>> = store.observe(uid).map { values ->
        values.filterValues { it != AppImportance.NORMAL }.map { (pkg, value) -> AppRule(pkg, null, value) }.sortedBy { it.packageName }
    }
    fun observeAppRules(context: UserContext): Flow<LoadState<List<AppRule>>> = commands.observe(context) { storedRules(context.ownerUid) }
    fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance): CommandTicket<AppRule> {
        if (commands.current() != context) return completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, "packageName")))
        return commands.submit(context) { store.write(context.ownerUid, pkg, importance); CommandResult.Applied(AppRule(pkg, null, importance)) }
    }
}
