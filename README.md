# Notification Insight

Notification Insight는 알림창을 비운 뒤에도 중요한 알림을 다시 볼 수 있는 Android 앱입니다. 선택한 앱의 알림을 휴대폰에 기록하고, 사용자가 정한 키워드와 앱별 중요도에 따라 분류합니다. 보관함에서는 알림 원문과 함께 왜 중요하게 분류됐는지도 확인할 수 있습니다.

## 화면 미리보기

| 홈 | 알림 상세 | 7일 리포트 |
| :---: | :---: | :---: |
| [![홈의 최근 중요 알림](docs/images/home-thumb.png)](docs/images/home.png) | [![장학금 알림의 중요 판정 근거](docs/images/detail-thumb.png)](docs/images/detail.png) | [![최근 7일간 알림 판정과 처리 방식](docs/images/report-thumb.png)](docs/images/report.png) |
| 오늘의 중요 알림 | 중요 판정 근거 | 7일간의 처리 방식 |

데모 영상으로 구성한 예시 화면입니다. 홈과 상세의 알림 문구는 제출용 예시로 바꿨습니다.

## 주요 기능

| 화면 | 할 수 있는 일 |
| --- | --- |
| 홈 | 오늘 받은 기본 알림 수, 중요·확인 필요 건수, 최근 중요 알림을 확인합니다. 숫자를 누르면 해당 조건의 목록이 열립니다. |
| 기록 | 앱 이름·제목·본문으로 검색하고 판정별로 필터링합니다. 상세에서 원문, 판정 근거, 알림을 누르거나 지운 시점 등 관측된 처리 기록을 확인합니다. |
| 보관함 | 중요 알림과 확인이 필요한 알림을 나누어 봅니다. 상세에서 중요·일반을 직접 지정하거나 최신 규칙으로 다시 분석할 수 있습니다. |
| 리포트 | 오늘·최근 7일·최근 30일의 판정 분포, 앱별 알림 수, 알림을 누르거나 지운 횟수와 처리까지 걸린 시간을 살펴봅니다. |
| 설정 | 수집할 앱을 선택하고 수집을 시작·중지합니다. 키워드, 앱별 중요도, 판정에 사용할 점수를 조정합니다. |

기록 탭의 기본 목록과 홈의 수신 건수는 **개별 알림**을 기준으로 합니다. Android가 여러 알림을 묶기 위해 만드는 그룹 요약과 진행 중 상태를 표시하는 지속 알림은 이 목록과 건수에서 제외합니다.

## 실행 방법

Android Studio에서 저장소 루트(`settings.gradle.kts`가 있는 폴더)를 엽니다. **Android SDK Platform 37**을 설치하고 **Gradle JDK를 25**로 설정한 뒤 프로젝트를 동기화합니다. 실행 기기는 **Android 8.0(API 26) 이상**을 사용합니다.

### 샘플 데이터로 화면 둘러보기

1. Android Studio에서 `app`의 `debug` 빌드를 기기 또는 에뮬레이터에 실행합니다.
2. 로그인 화면에서 **샘플 화면 보기**를 누릅니다. Firebase 설정이나 회원가입 없이 열 수 있습니다.
3. **기록**에서 예시 알림 하나를 열어 **판정 근거**를 확인합니다. 이어서 **리포트**에서 오늘의 판정 분포와 처리 방식을 볼 수 있습니다. 샘플은 예시 데이터로 동작하며, 실제 알림 수집과 중요도 직접 지정은 아래 절차에서 확인할 수 있습니다.

### 실제 알림으로 실행하기

1. Firebase 콘솔에서 실습용 프로젝트를 만들거나 팀 프로젝트를 엽니다. **프로젝트 설정 → 내 앱**에서 Android 앱의 패키지 이름을 `com.team8.notificationinsight.shared`로 등록합니다. 이미 등록했다면 해당 앱을 선택합니다. [Firebase Android 설정 안내](https://firebase.google.com/docs/android/setup)
2. 해당 앱의 `google-services.json`을 내려받아 `app/build.gradle.kts`와 같은 폴더에 둡니다. 이 파일은 저장소에서 제외됩니다. Firebase 콘솔의 **Authentication → Sign-in method**에서 **이메일/비밀번호**를 활성화하고 저장합니다. Android Studio에서 Gradle을 동기화하고 앱을 다시 빌드한 뒤, 앱에서 테스트 계정으로 회원가입합니다.
3. **수집 관리**에서 Android의 **알림 접근**을 허용합니다. 앱으로 돌아와 수집할 앱을 선택·저장하고 **수집 시작**을 누릅니다.
4. 선택한 앱에서 새 테스트 알림을 받은 뒤 **기록**을 엽니다. 해당 항목을 눌러 판정 근거를 확인하고, **중요**로 직접 지정한 뒤 **보관함 → 중요**에서 같은 알림을 확인할 수 있습니다.

수집은 시작 이후에 게시되는 알림부터 적용됩니다. 알림 원문과 판정 결과는 기기 안의 Room 데이터베이스에 계정별로 저장하며, Firebase는 사용자 인증에 사용합니다.

## 기술 구성

| 영역 | 사용 기술 |
| --- | --- |
| 언어·화면 | Kotlin, Jetpack Compose, Material 3 |
| 화면 상태·비동기 처리 | ViewModel, Kotlin Coroutines, Flow |
| 알림 수집 | Android `NotificationListenerService` |
| 저장·인증 | Room, Firebase Authentication |
| 빌드 | Gradle Wrapper 9.5.0, Android Gradle Plugin 9.3.2 |

## 빌드 및 테스트

저장소 루트에서 실행합니다.

| 작업 | Windows PowerShell | macOS / Linux |
| --- | --- | --- |
| Debug APK 빌드 | `.\gradlew.bat :app:assembleDebug` | `bash ./gradlew :app:assembleDebug` |
| 단위 테스트와 Lint | `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug` | `bash ./gradlew :app:testDebugUnitTest :app:lintDebug` |
| 연결된 기기에서 Android 테스트 | `.\gradlew.bat :app:connectedDebugAndroidTest` | `bash ./gradlew :app:connectedDebugAndroidTest` |
| 서명 전 Release APK 빌드 | `.\gradlew.bat :app:assembleRelease` | `bash ./gradlew :app:assembleRelease` |

Debug APK는 `app/build/outputs/apk/debug/app-debug.apk`에 생성됩니다.

## 팀원 및 역할

| 팀원 | 담당 영역 |
| --- | --- |
| 양승훈 | 알림 수집, 데이터베이스 설계·구현, 앱 기본 구조 및 통합 |
| 김현우 | 알림 중요도 분석, UI/UX, 홈 및 리포트 |
| 진승재 | 로그인·회원가입, 키워드 관리, 알림 상세 및 보관함 |

## 설계 문서

- [기능 명세](docs/NotificationInsight-specification.md)
- [화면 구성과 흐름](docs/NotificationInsight-screen-flow.md)
- [데이터베이스 설계](docs/NotificationInsight-database-design.md)
- [공통 모델과 인터페이스](docs/NotificationInsight-interface-design.md)
- [구현 계획과 팀 분담](docs/NotificationInsight-implementation-plan.md)
