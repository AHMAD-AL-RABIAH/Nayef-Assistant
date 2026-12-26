<p align="center">
  <img src="docs/nayef-logo.png" alt="Nayef (نايف) Logo" width="160" />
</p>

<h1 align="center">نايف — Nayef AI Assistant for Android</h1>

<p align="center">
  <strong>مساعد ذكي مستقل يعمل على أندرويد بالخلفية 24/7 — تحكّم كامل بالتطبيقات، استماع صوتي دائم بكلمة «يا نايف»، جدولة مهام يومية، وتعاون مباشر مع Gemini وClaude وChatGPT وAntigravity.</strong>
</p>

<p align="center">
  <em>Built with Native Kotlin, Jetpack Compose, Coroutines, Sherpa-ONNX, Shizuku &amp; Accessibility — based on the open-source <a href="https://github.com/wangzan101/Mika">Mika</a> runtime (Apache-2.0).</em>
</p>

---

## أبرز المميزات (Key Features)

- **استماع صوتي دائم بالخلفية (Always-On Wake Word — «يا نايف»):**
  - خدمة خلفية مستقرة (`WakeWordService`) مع زر تحكم سريع في شريط الإشعارات (`Quick Settings Tile`) وتشغيل تلقائي بعد إعادة التشغيل.
  - نادِ عليه بـ **«يا نايف»** أو **«نايف»** أو أي اسم مخصص تحدده في الإعدادات — سواء بأمر مباشر (*«يا نايف افتح جيمناي واكتب كود لعبة ثعبان»*) أو بالمناداة أولاً ثم إملاء الأمر.
- **تحكّم كامل ومستقل بالهاتف (Autonomous Phone Control):**
  - يفتح أي تطبيق، يقرأ الشاشة (Accessibility + رؤية + OCR عربي)، يضغط ويكتب ويتنقل بين التطبيقات تلقائياً بدون انتظار موافقات متكررة (عبر **وضع التنفيذ المستقل**، مع دعم **Shizuku / Wireless Debugging** بدون روت).
- **التعاون مع تطبيقات الذكاء الاصطناعي:**
  - قوالب جاهزة وأوامر ذكية لفتح والتحدث مع **Gemini** و**Claude** و**ChatGPT** و**Antigravity** (سواء عبر التطبيق المثبّت أو المتصفح المدمج) لكتابة الأكواد وتصميم البرامج والألعاب.
- **جدولة المهام اليومية والدورية (Scheduled Plans):**
  - اطلب منه صوتياً أو كتابياً جدولة أي مهمة يومية بتوقيت محدد وسينفذها تلقائياً في موعدها مع إعادة ضبط تلقائية بعد إعادة تشغيل الهاتف.
- **بناء تلقائي لملف APK عبر GitHub Actions:**
  - في كل تحديث على فرع `main`، يبني workflow **`Build Nayef APK`** تلقائياً نسختين جاهزتين للتثبيت:
    - `Nayef-arm64-<sha>.apk` (موصى به لأغلب الهواتف الحديثة)
    - `Nayef-universal-<sha>.apk`

---

## التثبيت والإعداد السريع (Quick Setup)

1. افتح تبويب **Actions → Build Nayef APK** وحمّل أحدث ملف `Nayef-APK-...` ثم ثبّت ملف `Nayef-arm64-*.apk` على هاتفك.
2. افتح تطبيق **نايف** واذهب إلى **الإعدادات → النموذج (Model)** وأضف مفتاح API (مثل Gemini أو OpenAI أو Claude أو OpenRouter أو سجّل بحسابك).
3. اذهب إلى **الإعدادات → عمليات الهاتف (Phone ops)** وأكمل خطوات تفعيل **إمكانية الوصول (Accessibility)** و**الشاشة الخلفية / Shizuku أو التصحيح اللاسلكي**، وتأكد من تفعيل **الوضع المستقل**.
4. اذهب إلى **الإعدادات → الاستماع الصوتي الدائم (يا نايف)** وفعّل الخدمة وامنح إذن المايكروفون واستثناء توفير البطارية.

---

## الترخيص والإسناد (License & Attribution)

This project is licensed under the **Apache License 2.0** (see [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE)).  
Built on top of the open-source [Mika](https://github.com/wangzan101/Mika) Android AI agent engine by Wang Zan and contributors.
