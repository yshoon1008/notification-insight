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
3. 실제 로그인은 팀 Firebase 프로젝트의 Android 앱(applicationId: com.team8.notificationinsight.shared)에 맞는 google-services.json을 app/에 두고 이메일/비밀번호 인증을 활성화합니다. 이 파일은 Git에서 제외합니다. 설정 없이도 빌드와 debug 샘플 진입은 가능하며 실제 로그인은 사용 불가로 표시합니다. [Firebase Android 설정](https://firebase.google.com/docs/android/setup)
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

기본 진입은 실제 인증 화면이며 로그인 후 홈으로 이동합니다. **수집 관리**에서 알림 접근을 허용하고 수집 앱을 선택·저장한 뒤 **수집 시작**을 누릅니다. 시작 후 새로 수신한 선택 앱 알림이 Room 기록 목록에 표시됩니다. 기존 OS 알림을 가져오거나 로그인만으로 자동 수집하지 않습니다. 기록의 앱 이름·제목·본문 검색을 사용할 수 있습니다.

로그아웃은 새 접수를 차단하고 원래 UID의 OFF 저장을 같은 큐로 처리한 뒤 인증을 종료합니다. 저장 실패 경고와 인증 종료 성공을 구분하며 기존 기록은 삭제하지 않습니다. 기동 시 수집 기준은 [기능 명세 4.6절](docs/NotificationInsight-specification.md#46-프로세스-재시작과-자동-재개)을 따릅니다. 같은 계정의 프로세스 복원은 저장 ON·유효 재개 허용·현재 조건을 확인하고, 직접 로그인·가입·계정 전환은 OFF로 준비합니다. 중지 보호 기록과 DB OFF가 모두 미확정이면 다음 기동의 중지 유지까지 보장하지 않으며 저장 재시도를 안내합니다.

debug의 미로그인·로그인 사용 불가 화면에서 **샘플 화면 보기**로 기존 합성 화면을 열 수 있습니다. 샘플 상단의 **알림 권한·연결 확인**을 누르면 개발용 확인 화면으로 이동합니다.
설정을 열고 돌아오면 권한을 다시 조회하며 실제 리스너 연결 여부는 별도로 표시합니다.
이 화면에서도 수집은 OFF이고 알림 내용·이벤트를 읽거나 저장하지 않습니다.
기기별 확인 절차는 [연결 확인 가이드](specs/001-notification-access-probe/quickstart.md)를 참고합니다.

**앱 목록 확인**에서는 런처로 실행 가능한 앱의 표시명과 패키지를 조회합니다.
본 앱은 제외하며 목록은 메모리에서만 사용합니다. 이 화면은 선택 설정을 저장하거나 수집을 시작하지 않습니다.
[앱 목록 확인 절차](specs/002-visible-app-catalog/quickstart.md)를 참고합니다.

## 코드 구조

홈의 **키워드** 또는 **설정 → 키워드**에서 문구 추가·수정·삭제와 활성 여부를 관리합니다. 추천 문구는 직접 눌렀을 때만 저장하며, 동일 계정에서 영문 대소문자가 다른 같은 문구도 중복으로 처리합니다.

홈의 **설정** 아이콘 또는 기록 화면의 **설정**에서 **앱 중요도**와 **판정 기준**을 엽니다. 앱 중요도는 낮음·보통·높음 선택 시 저장하고, 판정 기준의 세 점수는 편집 후 **저장**으로 확정합니다. 기본값 복원도 편집값에 먼저 적용하며 저장 전에는 반영하지 않습니다. 설정은 현재 계정에 저장되고, 하위 화면에서 뒤로 가면 설정 메뉴로, 메뉴에서 뒤로 가면 진입한 화면으로 돌아갑니다. 이 이동만으로 수집을 시작하지 않습니다.

**기록**에서는 검색과 전체·중요·확인 필요·일반·미분류 필터를 함께 사용하고, 각 알림의 처리 방식을 확인합니다. 필터 변경은 전달받은 기간·유형·앱 조건을 유지합니다. 상세와 설정을 왕복해도 목록 조건을 유지하며, 기록 탭을 직접 누르면 기본 전체 목록으로 이동합니다.

**설정 → 수집 관리**에서 권한·연결·수집 상태를 확인하고 시작·중지합니다. 홈·리포트·기록의 **수집 관리**에서도 같은 화면을 열 수 있습니다. 시작·중지·복구 저장 성공은 진입 화면으로, 실패는 관리 화면에 남아 결과를 안내합니다. **설정 → 수집할 앱**은 저장 후 설정으로 돌아가며 미저장 선택 취소는 확인합니다. 로그아웃과 전체 기록 삭제도 설정에서 실행합니다.

새 기본 알림은 저장된 키워드·앱 중요도·판정 기준을 한 트랜잭션에서 읽고 기기 안의 규칙 분석기로 판정합니다. 결과와 근거는 Room에 저장되어 목록에 갱신됩니다. `(광고)` 일반 확정에는 점수를 표시하지 않으며 그룹 요약·진행 중 알림은 자동 분석에서 제외합니다.

규칙을 바꿔도 과거 완료 기록을 자동 재분석하지 않습니다. 알림 상세의 **다시 분석**은 최신 규칙으로 새 시도를 시작하며 결과 성공을 미리 의미하지 않습니다. 중단된 RUNNING은 현재 계정에서 실패로 정리하고, 실패 기록은 직접 재시도합니다.

기록 또는 보관함의 항목을 누르면 상세에서 원문·저장된 자동 판정 근거·관측 반응을 확인할 수 있습니다. **중요/일반 직접 지정**은 자동 판정보다 우선하며 **자동 판정**을 선택하면 직접 지정만 해제합니다. 보관함은 최종 중요·확인 필요 영역으로 나뉘고 대기·실패는 기록 목록에서 확인합니다.

상세의 뒤로 가기와 개별 삭제 성공은 진입한 목록의 검색·영역·스크롤 위치로 돌아갑니다. 하단 탭을 직접 선택하면 해당 탭의 기본 조건으로 진입합니다. **모든 기록 삭제**는 검색 범위와 관계없이 현재 계정의 기록을 지우며, 수집 앱·키워드·판정 설정을 유지합니다.

홈은 오늘 수신한 전체 기록과 중요·확인 필요 건수, 전체 기간 보관함·키워드 카드·최근 중요 알림을 표시합니다. **리포트**는 오늘·7일·30일의 기본 알림 판정 분포, 앱별 건수·중요 수·처리 방식 분포를 표시합니다. 홈 중요 건수는 분석 제외 알림의 직접 중요 지정도 포함하며 리포트의 기본 중요 건수와 구분합니다. 지표에서 연 목록에는 같은 기간·유형·판정 조건을 적용하고 상세 왕복 뒤 원래 홈·리포트로 돌아갑니다.

기록 목록·상세·리포트는 현재 수집 구간에 연결된 기본 알림의 키만 OS에 확인해 처리 전·오래 남아 있음을 표시합니다. 관측 연결이 바뀌거나 조회 중 1분이 지나면 다시 확인합니다. 확인 실패·중지·단절·재시작으로 기존 키를 확인할 수 없으면 현재 상태 모름으로 표시합니다. 리포트는 **집계 새로고침**도 제공합니다. 묶음과 함께 제거된 기록은 개별 화면에서 해당 사유를 표시하고 리포트에서는 기타 제거로 집계합니다.

아래 경로의 ...는 com/team8/notificationinsight입니다.

| 경로 | 역할 |
| --- | --- |
| app/src/main/.../core/model | 공통 식별자·값·상태·조회 모델 |
| app/src/main/.../core/contract | 명령 티켓·컨트롤러·저장소·분석기·플랫폼 계약 |
| app/src/main/.../core/time | 날짜 갱신 소스 인터페이스 |
| app/src/main/.../platform/catalog | 런처 앱 조회와 필터·표시명 정책 |
| app/src/main/.../app | Application 소유의 실제 인증·수집·DB 주입과 공통 진입점 |
| app/src/main/.../data/auth | Firebase 인증과 공유 큐의 로그아웃 중지 저장 연결 |
| app/src/main/.../data/local · data/records | Room 저장·관측 조회·공통 기록 모델 변환 |
| app/src/main/.../platform/access · platform/time | 실제 리스너·권한·날짜/시각/시간대 신호 |
| app/src/main/.../ui/auth · ui/collection | 로그인·가입·앱 선택·수집 제어·기록 목록 |
| app/src/main/.../ui/record · ui/archive | 상세·직접 판정·삭제·최종 중요/확인 필요 보관함 |
| app/src/main/.../data/summary · ui/home · ui/statistics | 같은 DB 읽기 기준의 홈·리포트 집계와 화면 |
| app/src/main/.../data/analysis | 내부 분석 저장 경계 |
| app/src/main/.../ui/theme | 초기 공통 테마 |
| app/src/debug/.../sample | 합성 자료·읽기 전용 가짜 저장소·샘플 ViewModel |
| app/src/debug/.../app/AppEntry.kt | 실제 화면과 합성 샘플의 별도 진입 |
| app/src/debug/.../app/AppShell.kt · app/navigation | 합성 샘플 화면 탐색과 샘플 전용 경로 |
| app/src/debug/.../probe | 실제 서비스의 권한·연결 사실을 읽는 개발용 확인 화면 |
| app/src/release/.../app/AppEntry.kt | 공통 실제 앱 진입 |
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
실제 원문 수집·저장은 인증·권한·앱 선택·명시적 시작·저장 준비·백업 제외 조건을 모두 따릅니다. 보관함·통계 화면은 같은 공통 계약과 저장된 분석 결과를 사용합니다.

## 공유 파일 관리

각 PC의 SDK 경로, 인증 설정, 캐시, 개인 도구 설정, 실제 알림 원문은 Git에 포함하지 않습니다.
에이전트 지침·스킬·템플릿·실행 도구·개인 통합 설정은 각 개발 환경에서 관리하고 Git에 포함하지 않습니다.
개인 작업 결과·진행 상황·완료 표시·빌드/테스트/기기 검증 기록은 Git에서 제외되는 .local 안에 둡니다.
README·docs·공유 specs에는 팀 공통 명세·설계·담당·작업 정의·실행 방법·검증 기준만 둡니다.
개인 작업 기록은 별도 공유 요청 없이 공용 문서나 PR에 추가하지 않습니다.
