# 양승훈 님 인계 — 판정 기준·앱 중요도·분석 연결

김현우 담당 코드(명세 1.1 기준)를 실제 Room·수집·분석 실행에 붙이는 데 필요한 일을 모았다. 기준 문서는 명세서 1.1이고, 저장소 `docs/`(1.0)와 다르면 1.1을 따른다.

표시: **[작업 필요]** 이 문서대로 진행하면 되는 일 · **[당사자 판단 필요 — 확인 후 작업]** 먼저 정해야 하는 일

## 관련 브랜치·PR

| 순서 | 브랜치 | 내용 | base |
| --- | --- | --- | --- |
| 1 | `contract/analysis-1.1` (PR #1) | 1.1 공통 계약 변경 | `main` |
| 2 | `feature/analyzer` (PR #2) | 키워드 문구 함수·분석기 | 1 |
| 3 | `feature/theme` | 공통 테마·컴포넌트 | 1 |
| 4 | `feature/home` | 홈 화면 | 3 |
| 5 | `feature/rule-settings` | 판정 기준·앱 중요도 저장 경계·저장소·화면 | 4 |

## 1. [작업 필요] Room 저장 경계 두 개 구현

`app/src/main/.../data/settings/SettingsStores.kt`의 인터페이스 두 개를 Room DAO로 구현한다. 저장소 로직(검증·오류 변환·쓰기 순서)은 이미 있으므로 저장·조회만 하면 된다.

| 인터페이스 | 제안 스키마 | 규칙 |
| --- | --- | --- |
| `ScoringSettingsStore` | 사용자 설정 테이블에 `keyword_points`, `app_points`, `category_points` 열(NULL 허용). 세 열이 모두 NULL이면 "저장한 적 없음" | `observe`: 저장한 적 없으면 `null`. 읽기 실패는 Flow 예외로 끝냄(빈 값으로 바꾸지 않음). `write`: 세 값을 한 번에 |
| `AppImportanceStore` | `app_importance(owner_uid, package_name, importance)`, PK `(owner_uid, package_name)` | `observe`: 저장된 앱만 담은 맵. `write(NORMAL)`은 행 삭제 또는 NORMAL 저장 둘 다 가능 |

- 모든 쿼리는 `owner_uid`로 한정한다(AUTH-04).
- 수집 앱 선택과 다른 테이블·열이어야 한다. 선택을 해제해도 중요도를 지우지 않는다(APP-04).
- 계정 데이터 전체 삭제 정책에 이 두 값을 넣을지는 기존 설정 테이블과 같은 기준으로 맞춘다.

붙이는 곳(실제 AppContainer):

```kotlin
val appScope: CoroutineScope // 앱 수준 범위. 화면이 닫혀도 저장이 끝까지 가게
val scoring: ScoringSettingsRepository = LocalScoringSettingsRepository(RoomScoringSettingsStore(dao), appScope)
val appImportance = AppImportanceSettings(RoomAppImportanceStore(dao), appScope)
// RuleRepository 구현(진승재 님)에 appImportance를 넘긴다. jin-seungjae.md 참고
```

debug의 `sample/SampleSettingsStores.kt`가 같은 인터페이스의 메모리 구현이라 동작 예시로 볼 수 있다. 실제 경로에는 쓰지 않는다.

## 2. [작업 필요] AnalysisRunner(T-12)

- 분석 입력(`AnalysisInput`)에 `scoring`(판정 기준 점수)을 넣는다. 키워드·앱 중요도와 같은 트랜잭션에서 읽어 스냅샷으로 고정한다(명세 4.5, ANL-01).
- 판정 기준 읽기에 실패하면 기본값으로 계산하지 않고 분석 실패로 둔다(CFG-05, ANL-02). 저장한 적 없는 경우만 `ScoringSettings.DEFAULT`.
- `algorithmVersion`에는 `RuleBasedImportanceAnalyzer.ALGORITHM_VERSION`(`rules-1.1`)을 넣는다. 다르면 분석기가 거부한다.
- 그룹 요약·지속 알림은 지금처럼 분석기 호출 전에 제외한다. 분석기에 넘기면 예외다.
- `AnalysisOutput.score`가 `null`일 수 있다("(광고)" 일반 확정). `AutomaticAnalysis.score`도 `Int?`이므로 열을 NULL 허용으로 둔다.
- 분석기 예외는 계산 실패(`ANALYSIS_FAILED`)로 저장한다.

## 3. [작업 필요] 수집 쪽 필드

| 필드 | 채우는 법 | 근거 |
| --- | --- | --- |
| `PostedObservation.category` → `NotificationContent.category` | `StatusBarNotification.notification.category` 원래 문자열. 없으면 null | 명세 8.1 |
| 분류가 바뀌면 `contentVersion` 증가 | 분석 입력이 바뀌므로 제목·본문과 같은 취급 | COL-06 |
| `RemovalObservation.elapsedMillis` | 최초 관측~제거 관측, `SystemClock.elapsedRealtime` 같은 단조 시계. 같은 수집 구간에서만 유효, 아니면 null(시간 모름). 사유와 관계없이 남김 | 명세 6.3·10.3 |

## 4. [작업 필요] 내비게이션·설정

- `AppRoute.SCORING_CRITERIA`("판정 기준")를 추가해 두었다. 설정 화면에 "판정 기준"·"앱 중요도" 진입을 넣는다(명세 3.1).
- 화면 Composable과 ViewModel:
  - `ui/settings/ScoringSettingsScreen` + `ScoringSettingsViewModel(context, scoringRepository)`
  - `ui/settings/AppImportanceScreen` + `AppImportanceViewModel(context, ruleRepository, appCatalogPort, scoringRepository)`
  - `ui/home/HomeScreen` + `HomeViewModel(context, summaryRepository, calendarSource)`. 화면 복귀 때 `onScreenResumed()`
- 홈 숫자를 누르면 `HomeListTarget`이 온다. 목록 화면에는 `target.toQuery(queryId)`와 `archiveArea`를 그대로 넘긴다. 표시 수와 목록 건수가 같아야 한다(STAT-01).
- 하단 탭 이름은 "통계"가 아니라 "리포트"(명세 3.1). `AppRoute.STATISTICS`의 label만 바꾸면 된다.

## 5. [당사자 판단 필요 — 확인 후 작업]

- 기록 목록·필터·검색(LOG-01~03) 담당. 1.0 계획에서는 양승훈 님.
- 실기기 검증 기기와 대상 앱 2종, 각 앱의 `Notification.category` 부착 여부·제거 사유 관측 결과.
