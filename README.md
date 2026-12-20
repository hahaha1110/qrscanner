# qrscanner

화면에 보이는 QR 코드를 캡처해서 해당 주소를 브라우저로 바로 여는 Windows용 프로그램입니다.

같은 기능을 C#과 Java 두 가지로 구현했습니다. 둘 중 하나만 쓰면 됩니다.

| | C# 버전 | Java 버전 |
|---|---|---|
| 폴더 | `C#` | `Java` |
| 실행 | `QrSnip.exe` 더블클릭 | `run.bat` 또는 `QrSnip.jar` 더블클릭 |
| 필요한 것 | 64비트 Windows 10/11, .NET Framework 4.8 (최신 Windows에 기본 포함) | Windows 10/11, Java 8 이상 |

- `QrSnip.exe`와 `QrSnip.jar`는 각각 파일 하나로 동작하므로 그 파일만 다른 곳에 복사해도 됩니다.
- 두 버전은 같은 단축키를 쓰므로, 동시에 켜면 나중에 켠 쪽의 단축키가 동작하지 않습니다.
- Java 버전도 Windows 전용입니다. 전역 단축키와 창 선택에 Windows 기능을 사용합니다.

## 사용 방법

| 모드 | 단축키 | 동작 |
|---|---|---|
| ① 범위 지정 | `Ctrl+Alt+Q` | QR이 있는 부분을 드래그합니다 |
| ② 창 선택 | `Ctrl+Alt+W` | 원하는 창에 마우스를 올리고 클릭합니다 |
| ③ 전체 화면 | `Ctrl+Alt+E` | 누르면 바로 모든 모니터에서 QR을 찾습니다 |
| ④ 클립보드 이미지 | `Ctrl+V` | 복사해 둔 이미지에서 QR을 찾습니다 |
| ⑤ 이미지 파일 | 없음 | 파일을 고르거나 프로그램 창에 끌어다 놓습니다 |

- `Ctrl+Alt` 단축키는 프로그램 창을 최소화해도 동작합니다. `Ctrl+V`는 프로그램 창이 선택된 상태에서만 동작합니다.
- 캡처를 취소하려면 `ESC`나 마우스 오른쪽 버튼을 누릅니다.

## 인식 결과

- **웹 주소**: 기본 브라우저에서 바로 열립니다.
- **QR이 여러 개**: 목록에서 열 항목을 고릅니다. 범위 지정 모드는 빠른 인식을 우선하므로 일부만 찾을 수 있습니다.
- **웹 주소가 아닌 내용**(와이파이 정보, 일반 글자 등): 열지 않고 내용만 보여 주며, 복사할 수 있습니다.

> **주의:** QR이 하나면 확인 없이 바로 주소가 열립니다. 출처가 의심스러운 QR은 캡처하지 마세요.
> `http`와 `https` 주소만 열며, 파일 경로나 스크립트는 실행하지 않습니다.

## 문제 해결

- **QR을 찾지 못할 때**: QR 전체가 크고 선명하게 보이도록 확대한 뒤 다시 시도하세요.
- **단축키가 안 될 때**: 다른 프로그램이 같은 단축키를 쓰고 있으면 시작할 때 창 아래쪽에 표시됩니다. VMware 같은 가상 머신 안을 클릭해 둔 상태에서도 동작하지 않을 수 있습니다. 이때는 버튼을 사용하세요.

## 직접 빌드하기

실행 중인 프로그램을 닫고 각 폴더의 `build.bat`을 실행하면 됩니다.

### C#

Windows에 내장된 C# 컴파일러를 사용하므로 따로 설치할 것이 없습니다.

| 파일 | 설명 |
|---|---|
| `C#\src\QrSnip.cs` | 전체 소스 코드 |
| `C#\src\app.manifest` | 고해상도(DPI) 등 실행 설정 |
| `C#\lib\zxing.dll` | QR 인식 라이브러리 (EXE 안에 내장됨) |

### Java

JDK 9 이상이 필요합니다. 만들어진 JAR는 Java 8에서도 실행됩니다.

| 파일 | 설명 |
|---|---|
| `Java\src\qrsnip\Main.java` | 시작 지점, 중복 실행 방지 |
| `Java\src\qrsnip\MainFrame.java` | 메인 창과 다섯 가지 모드 |
| `Java\src\qrsnip\Overlay.java` | 범위 지정과 창 선택 화면 |
| `Java\src\qrsnip\QrDecoder.java` | QR 인식과 웹 주소 판별 |
| `Java\src\qrsnip\WinApi.java` | 전역 단축키, 창 목록 등 Windows 기능 |
| `Java\lib\*.jar` | 사용한 라이브러리 (JAR 안에 내장됨) |

## 사용한 라이브러리

- C#: [ZXing.Net](https://github.com/micjahn/ZXing.Net) 0.16.9 (Apache License 2.0)
- Java: [ZXing](https://github.com/zxing/zxing) 3.6.0 (Apache License 2.0), [JNA](https://github.com/java-native-access/jna) 5.19.1 (Apache License 2.0 또는 LGPL 2.1 이상)
