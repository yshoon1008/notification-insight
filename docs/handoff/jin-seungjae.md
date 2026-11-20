# 진승재 님 인계 — 앱 중요도 연결·키워드 문구·상세 화면

김현우 담당 코드(명세 1.1 기준)와 진승재 님 작업이 만나는 곳을 모았다. 기준 문서는 명세서 1.1이다.

표시: **[작업 필요]** 이 문서대로 진행하면 되는 일 · **[당사자 판단 필요 — 확인 후 작업]** 먼저 정해야 하는 일

## 1. [작업 필요] RuleRepository의 앱 중요도는 넘기기만

1.1에서 앱 중요도 저장·조회는 김현우가 맡는다(`data/settings/AppImportanceSettings`). 공통 계약은 그대로 `RuleRepository`이므로, 실제 RuleRepository 구현에서 앱 중요도 부분만 이 클래스에 넘기면 된다.

```kotlin
class RoomRuleRepository(
    /* 키워드 DAO 등 */
    private val appImportance: AppImportanceSettings,
) : RuleRepository {
    override fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>> =
        combine(observeKeywordCatalog(context), appImportance.observeAppRules(context)) { catalog, appRules ->
            when {
                catalog !is LoadState.Content -> catalog
                appRules is LoadState.Content -> LoadState.Content(catalog.value.copy(appRules = appRules.value))
                appRules is LoadState.Error -> appRules // 앱 중요도 읽기 실패를 "모두 보통"으로 바꾸지 않는다(APP-05)
                else -> LoadState.Loading
            }
        }

    override fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance) =
        appImportance.setAppImportance(context, packageName, importance)
}
```

debug의 `sample/SampleRepositories.kt`의 `FakeRuleRepository`가 같은 방식으로 되어 있다.

## 2. [작업 필요] 키워드 문구는 공통 함수로

`core/text/KeywordText.kt`(PR #2)를 등록·수정·중복 검사에 쓴다. 분석기와 같은 함수라 규칙이 어긋나지 않는다.

- `prepareKeywordText(input)`: 표시 문구(앞뒤 공백만 제거)와 비교 문구(영문 대소문자만 무시)
- `KeywordText.isStorable`: false면 `INVALID_INPUT`(빈 문구, KEY-06)
- 중복 검사는 `normalizedPhrase`로. 방향·활성 여부가 달라도 중복이다(KEY-07)

## 3. [작업 필요] 키워드가 비었을 때 추천 칩(KEY-10)

- 목록이 비어 있으면 추천 칩: 올리는 키워드 과제·마감·결제·배송 / 내리는 키워드 할인·이벤트
- 누르면 표시된 방향으로 등록. 사용자가 고르지 않은 키워드를 자동으로 넣지 않는다.

## 4. [작업 필요] 알림 상세 화면 구성(명세 1.1 3.3)

- 위에서부터: 알림 내용 → 판정 근거 → 처리 기록 → 직접 지정 → 하단 기록 삭제
- 판정 근거·처리 기록은 김현우가 별도 Composable로 만들어 넘긴다(작업 예정). 상세 화면에는 그 자리만 비워 두면 된다.
- 직접 지정 안내 문구는 "직접 지정하면 자동 판정보다 우선해요". "다음 판단에 반영" 문구와 보관 해제 버튼은 두지 않는다.
- 목록 행·배지는 `ui/component`의 `NotificationItem`, `JudgmentBadge`(`record.badge()`)를 쓰면 판정·분석 상태 표시가 다른 화면과 같아진다.

## 5. [당사자 판단 필요 — 확인 후 작업]

- Firebase 프로젝트와 설정 파일(`google-services.json`) 전달 방식. 이 파일은 Git에 넣지 않는다.
