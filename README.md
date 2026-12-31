# S-Gold Media Player

Версия: **0.11.0-alpha.5.7.35** (сборка 222).

S-Gold Media Player с интегрированными оригинальными библиотеками Yamaha MA-5 и Yamaha MA-7 из программ ATS-MA2 и MCP-MA7. Библиотеки запускаются в изолированном воркере в окружении Wine. Для исполнения x86-кода на ARM64 используется Box64. Окружение собрано на основе компонентов Winlator.

Режимы воспроизведения:

- MIDI: TeakLite DSP, MA-5, MA-7.
- MMF: MA-5, MA-7.
- MMF с дорожкой Type 3: только MA-7.

Перемотка MIDI работает по музыкальным событиям, без предварительной конвертации в аудио. Перемотки MMF пока нет. Есть одиночный и пакетный экспорт в MP3 через выбранный звуковой движок.

Возможны проблемы с совместимостью и ошибки.

В основе оригинального Media Player для Siemens лежит работа Маркуса Клука (Markus Kluck) и Даниэля Петерса (Daniel Peters), 2003–2004 гг.

В репозитории находятся исходники приложения. Фирменные библиотеки Yamaha, прошивки и другие необходимые для полной сборки ресурсы не входят в этот архив. Инструкции по проверке компиляции: [README.en.md](README.en.md). Сторонние лицензии: [THIRD_PARTY.md](THIRD_PARTY.md).

## Использованные проекты

- [QEMU-PMB887X](https://github.com/siemens-mobile-hacks/qemu-pmb887x)
- [Teakra](https://github.com/wwylele/teakra)
- [Yamaha ATS-MA2](https://manualzilla.com/doc/5739348/ma-2-authoring-tool-user-s-manual--ats-ma2)
- [Yamaha MCP-MA7](https://manualzz.com/doc/6650918/mcp-ma7-user-s-manual)
- [Winlator](https://github.com/brunodev85/winlator)
- [Wine](https://www.winehq.org/)
- [Box64](https://github.com/ptitSeb/box64)
- [Yamaha SMAF Player](https://github.com/akustikrausch/yamaha-smaf-player)
- [Tone.js MIDI](https://github.com/Tonejs/Midi)
- [MIDI.py](https://peterbillam.gitlab.io/pjb_lua/index.html#python)
- [LAME](https://lame.sourceforge.io/)
- [ALSA](https://www.alsa-project.org/wiki/Introduction)
