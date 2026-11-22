package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.rules.RuleCommands
import kotlinx.coroutines.flow.*

internal class LocalScoringSettingsRepository(private val store: ScoringSettingsStore, private val commands: RuleCommands) : ScoringSettingsRepository {
    override fun observeScoring(context: UserContext): Flow<LoadState<ScoringSettings>> =
        commands.observe(context) { store.observe(context.ownerUid).map { it ?: ScoringSettings.DEFAULT } }
    override fun setScoring(context: UserContext, settings: ScoringSettings): CommandTicket<ScoringSettings> {
        if (commands.current() != context) return completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        if (!settings.isValid) return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, "scoring")))
        return commands.submit(context) { store.write(context.ownerUid, settings); CommandResult.Applied(settings) }
    }
}
