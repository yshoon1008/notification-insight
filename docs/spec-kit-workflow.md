# notification-insight의 Spec Kit 사용법

Codex로 개발할 때 사용할 수 있는 **GitHub Spec Kit 1.3.0** 안내다.
`.agents/skills`에는 명세·설계·검토·구현 절차를 설명하는 스킬 9개를 로컬로 설치한다.
일반 Android Studio 개발에 Codex나 스킬 설치를 필수로 요구하지 않는다.

## 구성과 공유 범위

| 위치 | 역할 | 관리 |
| --- | --- | --- |
| `.agents/skills/speckit-*` | 공식 SKILL.md 9개 | 로컬·Git 제외, 원본 유지 |
| `.specify/templates` | 명세·계획·작업·체크리스트·개발 원칙 템플릿 | 공통 파일 |
| `.specify/scripts/powershell` | 템플릿 해석·경로/전제 확인·단계별 문서 준비 | 공통 파일 |
| `.specify/workflows` | 공식 작업 흐름 정의 | 공통 파일, 전체 흐름 자동 실행 안 함 |
| `.specify/integrations/speckit.manifest.json` | 공통 원본의 버전·해시 | 공통 파일 |
| `.specify/init-options.json`, `integration.json`, Codex manifest | 도구별 통합 설정·설치 상태 | 로컬·Git 제외 |
| `.specify/memory/constitution.md` | 프로젝트 개발 원칙 | 공통 파일 |
| `.specify/UPSTREAM-LICENSE` | 도구 원본 라이선스 | 공통 파일 |
| `tools/specify.ps1` | specify-cli 1.3.0 실행 도우미 | 공통 파일, 원본 유지 |
| `AGENTS.md` | 단계별 진행·현재 문서·스킬 참조 | 공통 파일 |

공식 스킬·템플릿·스크립트는 원본을 유지하고 프로젝트별 규칙은 constitution과 기능별 specs에 둔다.
제품 요구·설계·실행법은 이 저장소의 docs 및 README를 참조한다. 개인 작업 상태와 실행 결과는 Git에서 제외되는 로컬 기록에 둔다.

## 한 기능씩 진행

| 단계 | 스킬 | 결과 |
| --- | --- | --- |
| 개발 원칙 | `$speckit-constitution` | 프로젝트의 작업 범위·검증·협업 원칙 |
| 명세 | `$speckit-specify` | 한 기능의 spec.md |
| 명확화 | `$speckit-clarify` | 실제 남아 있는 결정만 확인 |
| 계획 | `$speckit-plan` | 그 기능의 plan.md·필요한 데이터/계약 설계 |
| 명세 검토 | `$speckit-checklist` | 요구사항 누락·모호함 확인 |
| 작업 분해 | `$speckit-tasks` | 작은 단위의 tasks.md |
| 일관성 분석 | `$speckit-analyze` | 명세·계획·작업의 충돌 확인 |
| 구현 | `$speckit-implement` | 사용자가 이번에 지정한 기능·작업 ID만 구현 |
| 구현 대조 | `$speckit-converge` | 해당 범위의 남은 차이를 작업으로 정리 |

각 요청에서는 요청한 단계까지만 진행한다. 전체 작업 목록이나 공식 full-cycle workflow가 있다는 이유로
남은 단계·구현 전체를 자동 실행하지 않는다. 스킬의 일반 설명보다 사용자의 현재 범위가 우선한다.
앞으로 추가 기능을 구현할 때는 기존 docs의 결정과 현재 코드를 근거로 필요한 기능만 명세화한다.
이미 생성한 코드를 없애고 처음부터 다시 구현하는 절차로 사용하지 않는다.

담당 기능의 명세 작성 요청 예시:

```text
$speckit-specify <담당 작업 ID>의 기능 명세를 작성한다.
docs의 기능·DB·인터페이스 설계를 참조하고 기존 결정을 다시 정하지 않는다.
이번에는 앱 코드·테스트를 작성하거나 빌드하지 않는다.
```

명세·계획·작업 문서는 기능별 `specs/<번호>-<이름>/`에 둔다.
해당 기능의 문서 생성은 specify 단계에서 시작하며, 문서 존재와 실제 기능 완료를 구분한다.
공유 tasks.md에는 작업 정의·의존성·완료 기준만 둔다. 개인 완료 체크와 단계별 실행 결과는 .local의 별도 작업 기록에 남긴다.
스킬의 결과 기록 지침을 적용할 때도 개인 진행 상황·빌드/테스트/기기 검증 결과를 공유 specs나 docs에 자동으로 옮기지 않는다.

## Codex에서 읽히는 위치

settings.gradle.kts와 AGENTS.md가 있는 저장소 루트를 작업 폴더로 연다.
Codex는 현재 작업 디렉터리에서 저장소 루트까지의 `.agents/skills`를 읽으므로
저장소보다 상위 폴더에서 시작한 작업은 하위 프로젝트의 스킬을 자동 발견하는 범위와 다를 수 있다.
스킬이 목록에 보이지 않으면 새 프로젝트 루트에서 다시 열어 확인하고 필요할 때 Codex를 재시작한다.
[OpenAI 공식 스킬 안내](https://learn.chatgpt.com/docs/build-skills)

설치한 스킬의 이름·위치를 확인하고, 실행할 단계의 SKILL.md를 읽어 지침을 적용한다.

## 팀원의 로컬 설치

프로젝트 문서와 도구 지원 파일은 공유하지만 `.agents`는 공유하지 않는다.
팀원이 Codex 스킬을 사용할 때는 uvx와 사용 가능한 Python 환경을 준비한 뒤 다음을 실행한다.

```powershell
.\tools\specify.ps1 integration install codex --script ps --integration-options='--events false'
```

CLI는 specify-cli 1.3.0으로 고정하고 `.local/spec-kit`에 캐시를 만든다.
Codex를 사용하지 않는 팀원은 일반 Android Studio 개발에 이 설치가 필요하지 않다.

공식 원본: [GitHub Spec Kit v1.3.0](https://github.com/github/spec-kit/tree/v1.3.0).
