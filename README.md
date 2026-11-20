# notification-insight

앱별 알림과 사용자 규칙을 바탕으로 중요한 알림을 선별·보관하는 Android 3인 팀 프로젝트입니다.
기능 요구사항과 설계는 아래 기준 문서를 참고합니다. 이 README는 개발 환경·실행법·코드 구조·협업 기준을 안내합니다.

## 개발 환경

| 항목 | 프로젝트 설정 |
| --- | --- |
| Android Gradle Plugin | 9.3.2 |
| Gradle Wrapper | 9.5.0, SHA-256 검증 사용 |
| Gradle 실행 JDK | 25 |
| Compose compiler plugin | 2.2.10 |
| Compose BOM | 2026.02.01 |
| compileSdk / targetSdk | 37 |
| minSdk | 26 |
| namespace | com.team8.notificationinsight |
| applicationId | com.team8.notificationinsight.shared |

도구·의존성 버전은 Gradle 설정과 버전 카탈로그로 관리합니다.
Gradle 실행용 JDK 25와 앱의 Java 17 바이트코드 대상은 서로 다른 설정입니다.
AGP의 내장 Kotlin을 사용하므로 org.jetbrains.kotlin.android 플러그인을 별도로 추가하지 않습니다.
[Android 내장 Kotlin 안내](https://developer.android.com/build/migrate-to-built-in-kotlin),
[Gradle Java 호환성](https://docs.gradle.org/current/userguide/compatibility.html)

## 실행과 검증

1. Android Studio에서 settings.gradle.kts가 있는 저장소 루트를 엽니다.
2. Android SDK 37과 Gradle JDK 25를 설정합니다. 각자 SDK 경로는 local.properties에 둡니다.
3. Gradle 동기화 후 app의 debug 변형을 실행합니다. 현재 샘플 실행에는 Firebase 설정이 필요하지 않습니다.
4. 공통 계약·화면·저장소 변경 시 해당 범위의 빌드와 검증을 수행합니다.

Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
.\gradlew.bat :app:assembleRelease
```

macOS·Linux:

```shell
bash ./gradlew :app:assembleDebug
bash ./gradlew :app:testDebugUnitTest :app:lintDebug
bash ./gradlew :app:assembleRelease
```

release 빌드 명령은 unsigned APK를 생성합니다. 개인 빌드·테스트·기기 실행 기록은 Git에서 제외되는 로컬 메모에 보관합니다.

debug 앱 상단의 **알림 권한·연결 확인**을 누르면 개발용 확인 화면으로 이동합니다.
설정을 열고 돌아오면 권한을 다시 조회하며 실제 리스너 연결 여부는 별도로 표시합니다.
이 화면에서도 수집은 OFF이고 알림 내용·이벤트를 읽거나 저장하지 않습니다.
기기별 확인 절차는 [연결 확인 가이드](specs/001-notification-access-probe/quickstart.md)를 참고합니다.

**앱 목록 확인**에서는 런처로 실행 가능한 앱의 표시명과 패키지를 조회합니다.
본 앱은 제외하며 목록은 메모리에서만 사용합니다. 이 화면은 선택 설정을 저장하거나 수집을 시작하지 않습니다.
[앱 목록 확인 절차](specs/002-visible-app-catalog/quickstart.md)를 참고합니다.

## 코드 구조

아래 경로의 ...는 com/team8/notificationinsight입니다.

| 경로 | 역할 |
| --- | --- |
| app/src/main/.../core/model | 공통 식별자·값·상태·조회 모델 |
| app/src/main/.../core/contract | 명령 티켓·컨트롤러·저장소·분석기·플랫폼 계약 |
| app/src/main/.../core/text | 키워드 문구 공통 함수(표시·비교 문구, 제목·본문 일치) |
| app/src/main/.../core/time | 날짜 갱신 소스 인터페이스 |
| app/src/main/.../analysis | 규칙 점수 분석기(ImportanceAnalyzer 구현)·알림 분류 신호 |
| app/src/main/.../platform/catalog | 런처 앱 조회와 필터·표시명 정책 |
| app/src/main/.../app | UI 주입 경계·개발 브라우저·논리 경로·복귀 문맥 |
| app/src/main/.../data/analysis | 내부 분석 저장 경계 |
| app/src/main/.../ui/theme | 초기 공통 테마 |
| app/src/debug/.../sample | 합성 자료·읽기 전용 가짜 저장소·샘플 ViewModel |
| app/src/debug/.../app/AppEntry.kt | 샘플 주입·권한/연결 확인 화면 진입 |
| app/src/debug/.../probe | 권한 포트·연결 콜백·개발용 확인 화면. debug manifest에만 서비스 등록 |
| app/src/release/.../app/AppEntry.kt | 실제 기능 미연결 안내 |
| app/src/test / app/src/testDebug | 공통 경계·샘플 단위 검증 |

UI는 상태·콜백을 사용하고 ViewModel은 저장소 인터페이스를 호출합니다.
Room·Firebase·리스너의 구체 타입을 공통 모델에 넣지 않습니다.

## 팀 분담과 작업 시작

| 팀원 | 담당 영역·분담안 |
| --- | --- |
| 양승훈 | 알림 수집·DB·앱 뼈대·통합 |
| 김현우 | 알림 가치 분석·UI/UX·홈·통계 |
| 진승재 | 로그인·키워드 CRUD·상세·보관함 |

세부 작업 ID·파일 소유 범위·선행 조건은 [구현 작업 계획](docs/NotificationInsight-implementation-plan.md)을 확인합니다.
추가 화면·DAO 분담은 계획안으로 구분하고 실제 착수 전에 팀원 간 조정합니다.

- 담당 기능의 명세·설계·공통 계약을 읽고 작업 범위를 정합니다.
- 기능 브랜치에서 작업하고 변경 동작·재현 방법·확인 절차를 PR에 적습니다. 개인 실행 결과는 별도 공유 요청이 있을 때만 전달합니다.
- Gradle·Manifest·공통 모델·Database·최종 내비게이션 변경은 관련 담당자와 조정합니다.
- 공통 계약을 바꾸면 호출부·샘플·문서도 함께 갱신합니다.

## 기준 문서

- [기능 명세](docs/NotificationInsight-specification.md)
- [화면 흐름](docs/NotificationInsight-screen-flow.md)
- [DB 설계](docs/NotificationInsight-database-design.md)
- [공통 모델·연결 인터페이스](docs/NotificationInsight-interface-design.md)
- [구현 작업 계획·검증 ID 대응](docs/NotificationInsight-implementation-plan.md)

이 저장소의 docs를 기능·설계·작업 기준으로 사용합니다.
실제 원문 수집·저장은 명세의 인증·권한·앱 선택·수집 제어·백업 제외 조건을 갖춘 뒤 연결합니다.

## 공유 파일 관리

각 PC의 SDK 경로, 인증 설정, 캐시, 개인 도구 설정, 실제 알림 원문은 Git에 포함하지 않습니다.
에이전트 지침·스킬·템플릿·실행 도구·개인 통합 설정은 각 개발 환경에서 관리하고 Git에 포함하지 않습니다.
개인 작업 결과·진행 상황·완료 표시·빌드/테스트/기기 검증 기록은 Git에서 제외되는 .local 안에 둡니다.
README·docs·공유 specs에는 팀 공통 명세·설계·담당·작업 정의·실행 방법·검증 기준만 둡니다.
개인 작업 기록은 별도 공유 요청 없이 공용 문서나 PR에 추가하지 않습니다.
