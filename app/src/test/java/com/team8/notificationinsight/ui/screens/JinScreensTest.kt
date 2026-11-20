package com.team8.notificationinsight.ui.screens

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.auth.validateSignIn
import com.team8.notificationinsight.data.auth.validateSignUp
import com.team8.notificationinsight.ui.archive.archiveQuery
import com.team8.notificationinsight.ui.auth.AuthMode
import com.team8.notificationinsight.ui.auth.authFeedback
import com.team8.notificationinsight.ui.keywords.closesEditor
import com.team8.notificationinsight.ui.record.recordCommandMessage
import org.junit.Assert.*
import org.junit.Test

/** 로그인 입력 검사·오류 안내, 키워드 입력창 닫기, 상세 명령 문구, 보관함 조회 조건. */
class JinScreensTest {
    private fun rejected(code: AppCode, field: String? = null) = CommandResult.Rejected(Rejection(code, field))

    @Test fun signInNeedsEmailShapeAndAPassword() {
        assertEquals("email", validateSignIn("no-at-sign", "pw")?.inputField)
        assertEquals("email", validateSignIn("a@b", "pw")?.inputField)
        assertEquals("password", validateSignIn(" a@b.com ", "")?.inputField)
        assertNull(validateSignIn(" a@b.com ", "x"))
    }

    @Test fun signUpChecksLengthThenConfirmation() {
        assertEquals("password", validateSignUp("a@b.com", "12345", "12345")?.inputField)
        assertEquals("confirmation", validateSignUp("a@b.com", "123456", "123457")?.inputField)
        assertNull(validateSignUp("a@b.com", "123456", "123456"))
    }

    @Test fun authErrorsSeparateFieldsCredentialsAndNetwork() {
        assertEquals("email", authFeedback(rejected(AppCode.AUTHENTICATION_FAILED, "email"), AuthMode.SIGN_UP)?.first)
        assertEquals(null to "이메일 또는 비밀번호가 맞지 않아요.", authFeedback(rejected(AppCode.AUTHENTICATION_FAILED), AuthMode.SIGN_IN))
        val network = authFeedback(CommandResult.Failed(AppError(AppCode.AUTHENTICATION_FAILED, retryable = true)), AuthMode.SIGN_IN)
        assertTrue(network!!.second.contains("네트워크"))
        assertNull(authFeedback(CommandResult.Applied(Unit), AuthMode.SIGN_IN))
    }

    @Test fun keywordEditorClosesOnlyOnSuccessOrDeletedTarget() {
        assertTrue(closesEditor(CommandResult.Applied(Unit)))
        assertTrue(closesEditor(rejected(AppCode.NOT_FOUND)))
        assertFalse(closesEditor(rejected(AppCode.DUPLICATE_KEYWORD, "phrase")))
        assertFalse(closesEditor(rejected(AppCode.INVALID_INPUT, "phrase")))
        assertFalse(closesEditor(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, retryable = true))))
    }

    @Test fun recordCommandsTellUnconnectedApartFromFailure() {
        assertNull(recordCommandMessage(CommandResult.Applied(Unit)))
        assertEquals("아직 기록 저장소가 연결되지 않았어요.",
            recordCommandMessage(CommandResult.Failed(AppError(AppCode.IMPLEMENTATION_UNAVAILABLE, retryable = false))))
        assertEquals("이미 삭제된 기록이에요.", recordCommandMessage(rejected(AppCode.NOT_FOUND)))
    }

    @Test fun archiveTabsFilterByFinalJudgmentAcrossAllTypes() {
        assertEquals(FinalFilter.IMPORTANT, archiveQuery(ArchiveArea.IMPORTANT).finalFilter)
        assertEquals(FinalFilter.REVIEW, archiveQuery(ArchiveArea.REVIEW).finalFilter)
        // 제외 유형도 직접 중요로 지정하면 보관함에 들어와야 한다(ARC-01).
        assertEquals(TypeScope.ALL, archiveQuery(ArchiveArea.IMPORTANT).typeScope)
    }
}
