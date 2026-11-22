package com.team8.notificationinsight.ui.common

import com.team8.notificationinsight.core.model.CollectionSnapshot
import com.team8.notificationinsight.core.model.ControlWriteKind
import com.team8.notificationinsight.core.model.SignOutReceipt
import com.team8.notificationinsight.core.model.UserContext

internal const val RESTART_MAY_RESUME_NOTICE = "중지 상태를 저장하지 못했습니다. 다시 실행하면 수집이 재개될 수 있습니다. 다시 저장해 주세요."

internal fun collectionPersistenceNotice(context: UserContext, snapshot: CollectionSnapshot): String? {
    if (snapshot.context != context || snapshot.effectiveDesired) return null
    val failure = snapshot.controlWriteError ?: return null
    return when {
        failure.restartMayResume -> RESTART_MAY_RESUME_NOTICE
        failure.kind == ControlWriteKind.STOP -> "중지 설정은 저장하지 못했지만 자동 재개는 차단됐습니다. 중지 설정 저장을 다시 시도해 주세요."
        else -> null
    }
}

internal fun canRequestCollectionStop(context: UserContext, snapshot: CollectionSnapshot, busy: Boolean): Boolean =
    snapshot.context == context && (snapshot.effectiveDesired || busy || snapshot.controlWriteError?.restartMayResume == true)

internal fun signOutPersistenceNotice(receipt: SignOutReceipt): String? = when {
    !receipt.authenticationEnded -> "로그아웃 상태를 확인하지 못했습니다. 다시 확인해 주세요."
    receipt.stopPersisted -> null
    receipt.restartMayResume -> "로그아웃했습니다. $RESTART_MAY_RESUME_NOTICE"
    else -> "로그아웃했습니다. 중지 설정은 저장하지 못했지만 자동 재개는 차단됐습니다."
}
