# Launch the extended Jali Workbench

Use PowerShell 7, Java 17 or newer, a built Jali JAR, and an existing private Jali home. Run the launcher from the repository root. Set the engine's management and Production listeners to loopback for local use. Stop an existing Jali instance cleanly before launching another against the same home.

```powershell
pwsh -NoProfile -File ./extensions/jali-workbench/Start-JaliWorkbench.ps1 `
  -Jar ./JaliWebEcosystem/target/jali.jar `
  -JaliHome "$env:LOCALAPPDATA/JaliWebEcosystem/home"
```

On other systems, pass the path to your private Jali home with `-JaliHome`. Open the management URL printed by Jali and choose **Documentation**. The handbook follows the selected English or Persian language. Existing installation, sign-in, and project permissions still apply.

Add `-ValidateOnly` to verify that the JAR and extension assets can be loaded, then exit without starting the engine. The launcher builds four files in a temporary classpath directory. Each file starts with the exact asset bytes from the JAR and ends with the corresponding extension. The engine runs from its original JAR with the temporary directory first on the classpath. The launcher removes that directory after the Java process exits.

## راه‌اندازی محیط کار توسعه‌یافتهٔ جالی

به PowerShell 7، جاوای ۱۷ یا جدیدتر، فایل ساخته‌شدهٔ JAR و پوشهٔ خصوصی جالی نیاز دارید. دستور بالا را از ریشهٔ مخزن اجرا کنید. مسیر فایل JAR را در `-Jar` و مسیر پوشهٔ موجود جالی را در `-JaliHome` وارد کنید. برای استفادهٔ محلی، شنونده‌های مدیریت و انتشار را روی نشانی حلقهٔ محلی تنظیم کنید. اگر موتور از پیش با همین پوشه اجرا شده است، ابتدا آن را به‌طور عادی متوقف کنید.

نشانی مدیریت را که موتور چاپ می‌کند باز کنید و از منوی کناری **مستندات** را انتخاب کنید. زبان راهنما از زبان فارسی یا انگلیسی انتخاب‌شده در محیط کار پیروی می‌کند. وضعیت نصب، ورود و مجوزهای همان پروژه همچنان معتبرند.

برای بررسی فایل‌ها پیش از اجرا، گزینهٔ `-ValidateOnly` را اضافه کنید. راه‌انداز، فایل‌های اصلی را از JAR می‌خواند و افزونه‌ها را در چهار فایل موقت به انتهای نسخهٔ اصلی می‌افزاید. موتور با JAR اصلی اجرا می‌شود و پس از پایان فرایند جاوا، پوشهٔ موقت پاک می‌شود.
