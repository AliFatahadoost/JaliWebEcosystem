# راهنمای توسعه‌دهندگان Jali Ecosystem

> این راهنما رفتار نسخه فعلی Jali در همین مخزن کد را توضیح می‌دهد. مواردی که هنوز پیاده‌سازی نشده‌اند به‌عنوان قابلیت قطعی معرفی نمی‌شوند.

## ۱. Jali چیست؟

Jali یک محیط توسعه و انتشار خودمیزبان است. پنل مدیریت، پروژه‌ها، مدیریت پایگاه داده، صفحات و کامپوننت‌های نسخه‌بندی‌شده، Web Serviceها، ماژول‌های Java، اجرای Stage و انتقال کنترل‌شده به Production را در یک محیط جمع می‌کند.

### مفاهیم اصلی

- **Jali Home**: پوشه نصب شامل تنظیمات، گزارش‌ها، پوشه پروژه‌ها و داده‌های اجرایی.
- **پنل مدیریت**: بخش کنترلی Jali که رابط کاربری و APIهای مدیریتی را ارائه می‌کند.
- **پروژه**: برنامه‌ای مستقل با تنظیمات، فایل‌ها، تاریخچه نسخه و پایگاه‌های داده Stage و Production.
- **Stage**: محیط توسعه؛ Commit و تغییر نسخه فعال در این محیط اعمال می‌شود.
- **Production**: محیط انتشار؛ فقط از طریق روند Promotion/Deployment تغییر می‌کند.
- **Artifact**: شیء نسخه‌بندی‌شده مانند Page، Component، Table، Procedure، View، Easy Web Service، Java Module یا کتابخانه.
- **Version**: snapshot تغییرناپذیر یک Artifact؛ Commit جدید نسخه قبلی را بازنویسی نمی‌کند.
- **ACTIVE**: نسخه‌ای که در حال حاضر برای Stage انتخاب شده است.
- **Purpose**: توضیح الزامی درباره دلیل ایجاد Artifact و مسئولیت آن.
- **Commit Message**: خلاصه تغییرات همان نسخه.
- **Dependency**: ارتباط نسخه‌ای بین دو Artifact؛ برای مثال Page از Component یا Web Service از Procedure مشخصی استفاده می‌کند.

## ۲. نصب و ورود

۱. برنامه Jali را با پوشه Home تنظیم‌شده اجرا کنید. پورت پیش‌فرض پنل `9090` است.
۲. روی همان ماشین، نشانی `http://127.0.0.1:9090/` را باز کنید.
۳. اتصال System Database را در نصب‌کننده تنظیم کنید. این پایگاه داده برای کنترل و مدیریت Jali است و با دیتابیس پروژه‌ها متفاوت است.
۴. Migrationهای ثبت‌شده System Database را بررسی و اجرا کنید.
۵. مدیر اصلی محلی را بسازید. اطلاعات این حساب در فایل‌های تنظیمات محلی ذخیره می‌شود، نه در جدول کاربران توسعه‌دهنده.
۶. وارد شوید و حساب‌های Developer و مجوزهای پروژه‌ای آن‌ها را در Users & Access ایجاد کنید.

حساب مدیر اصلی فقط از اتصال loopback قابل استفاده است. حساب‌های Developer هویت‌های جداگانه و ذخیره‌شده در System Database هستند. رمزها و اطلاعات اتصال دیتابیس را در کد پروژه، localStorage مرورگر یا پیام Commit قرار ندهید.

## ۳. پروژه و جداسازی محیط‌ها

هر پروژه Context، پوشه‌ها، Artifactها و پایگاه‌های داده مخصوص خود را دارد. انتخاب پروژه فعال در Workbench مشخص می‌کند صفحات مدیریتی روی کدام پروژه کار کنند.

- توسعه و Commit روی Stage انجام می‌شود.
- دیتابیس Stage معمولاً `stage_<project>DB` است.
- دیتابیس Production معمولاً `<project>DB` است.
- مشاهده Production به معنی انتقال کد یا اعمال تغییرات Schema نیست.
- پیش از Promotion، رفتار نسخه فعال Stage را آزمایش کنید.

مسیرهای Context را از صفحه Projects بخوانید. در کد قابل استفاده مجدد، IP یا پورت ثابت یک ماشین را hard-code نکنید. توابعی مانند `JaliUtils.imageUrl()` و `JaliUtils.getInfoFromApi()` نسبت به Context فعلی پروژه کار می‌کنند.

## ۴. کاربر، احراز هویت و مجوزها

Jali از Tokenهای opaque و ذخیره‌شده/اعتبارسنجی‌شده در سرور استفاده می‌کند و برای نشست پنل از JWT استفاده نمی‌کند. Authentication مشخص می‌کند چه کسی وارد شده است؛ Authorization مشخص می‌کند آن کاربر در کدام پروژه و برای چه عملی مجاز است.

مجوزها در API سمت سرور هم بررسی می‌شوند. مخفی کردن یک Tab در مرورگر فقط برای تجربه کاربری است و مرز امنیتی محسوب نمی‌شود. دسترسی خواندن یک پروژه به معنی دسترسی نوشتن، اجرای SQL، Promotion، مدیریت کاربر یا مشاهده سورس نیست.

هنگام فراخوانی APIها، خطای `401` را به معنی نبود نشست معتبر و `403` را به معنی نداشتن مجوز لازم در نظر بگیرید.

## ۵. چرخه عمر Artifact و JaliVC

۱. Artifact را در ماژول مربوط ایجاد کنید.
۲. Draft را در Editor تغییر دهید؛ Draft تا قبل از Commit یک نسخه ثبت‌شده Stage نیست.
۳. Commit Message و Purpose کامل وارد کنید.
۴. Commit یک نسخه غیرقابل‌تغییر با نویسنده، زمان، پیام، هدف، فایل‌ها و وابستگی‌ها ایجاد می‌کند.
۵. نسخه Commit‌شده به‌صورت خودکار ACTIVE در Stage می‌شود؛ در صورت نیاز می‌توان نسخه دیگری را فعال کرد.
۶. تاریخچه و Dependencyها را در JaliVC بررسی کنید.
۷. پس از تست Stage و بررسی هشدارها، نسخه موردنظر را به Production منتقل کنید.

نسخه‌های قدیمی برای بررسی دقیق تغییرات، تشخیص نویسنده و دلیل تغییر، مقایسه و بازگشت به نسخه قبلی نگهداری می‌شوند. پوشه نسخه Commit‌شده را مستقیماً تغییر ندهید.

هر Dependency نسخه دقیقی را که Artifact وابسته در زمان Commit استفاده کرده است ثبت می‌کند. اگر نسخه هدف تغییر کند یا حذف شود، Artifact وابسته ممکن است DIRTY یا BLOCKED شود. این وضعیت هشدار برای بازبینی است و لزوماً به معنی خراب بودن قطعی کد نیست. پیش از Acknowledge یا تغییر وابستگی، نسخه Pin‌شده و نسخه فعلی را مقایسه کنید. مورد Blocked یا دارای تعارض حل‌نشده نباید به Production منتقل شود.

## ۶. ماژول Database

ماژول Database به دیتابیس پروژه انتخاب‌شده متصل است. عملیات توسعه به Stage هدایت می‌شود و Production در Workbench فقط خواندنی است.

### Schema و Objectها

Schema یک فضای نام برای اشیای SQL است. در هر Schema می‌توان Table، View، Procedure و Function را مشاهده کرد. برای Table و View، متادیتای ستون‌ها شامل ترتیب، نوع داده، طول برحسب بایت، precision، scale، nullable بودن، identity و مقدار پیش‌فرض است.

### جدول داده و SQL Workbench

Grid برای مشاهده و تغییر کنترل‌شده ردیف‌های Stage است. برای Update/Delete امن درون Grid، جدول باید کلید پایدار (معمولاً Primary Key) داشته باشد. برای Query و تغییر ساختار از SQL Workbench استفاده کنید و قبل از اجرای دستور، محیط و دیتابیس مقصد را کنترل کنید.

تغییر داده (`INSERT`، `UPDATE`، `DELETE`) با تغییر تعریف Schema یکسان نیست و رفتار Version/Audit جداگانه‌ای دارد. از SQL Workbench برای دور زدن مجوزها یا نوشتن در Production استفاده نکنید.

## ۷. Pages و Components

UI Builder شامل Pages و Components قابل استفاده مجدد است. نسخه هر Page یا Component یک پوشه با یک فایل HTML ورودی و فایل‌های CSS/JavaScript مرتبط است.

- HTML ساختار صفحه را مشخص می‌کند.
- CSS ظاهر را مشخص می‌کند.
- JavaScript رفتار سمت مرورگر را پیاده می‌کند.
- Draft مرورگر تا وقتی Commit موفق نشود نسخه ثبت‌شده Stage نیست.
- برای هر Component نام Tag، ورودی‌ها و Purpose روشن تعریف کنید.

### کامپوننت سفارشی JaliTML

در Component می‌توان Tag سفارشی، self-closing بودن، پارامترها، Required/Optional بودن و مقدار پیش‌فرض را تعریف کرد. در قالب HTML از tokenهایی مانند `#src` و `#color` استفاده می‌شود. در Page، Tag سفارشی با مقادیر ورودی فراخوانی می‌شود. Jali هنگام اجرای Stage کامپوننت را expand می‌کند و برای نسخه Production نیز خروجی نهایی را آماده می‌کند تا مرورگر با Tag تعریف‌نشده Jali روبه‌رو نشود.

قالب کامپوننت را کوچک نگه دارید، مقادیر اجباری را اعتبارسنجی کنید و ورودی غیرقابل‌اعتماد را به‌عنوان HTML خام وارد نکنید. فایل CSS را فقط از مسیر CSS و فایل JS را فقط از مسیر JS وارد کنید.

## ۸. Easy Web Services

Easy Web Service یک REST endpoint تعریف‌شده از طریق UI است و نیازی به نوشتن کلاس Java ندارد. تنظیمات آن شامل موارد زیر است:

- متد HTTP مانند GET، POST، PUT، PATCH یا DELETE؛
- مسیر endpoint؛
- ورودی‌ها با نام، نوع، منبع URL/BODY/DEFAULT و وضعیت Required؛
- Procedure ذخیره‌شده‌ای که منطق اصلی را اجرا می‌کند؛
- نیاز یا عدم نیاز به اجرای Hook احراز هویت.

Jali ورودی‌های تعریف‌شده را به پارامترهای Procedure متصل و درخواست را اعتبارسنجی می‌کند. درخواست نامعتبر پاسخ `400` می‌گیرد و ساختار ورودی مورد انتظار در payload خطا نمایش داده می‌شود. پاسخ موفق، اولین Result Set خروجی Procedure به‌صورت JSON (آرایه‌ای از Objectها) است.

نسخه Web Service، نسخه Procedure مورد استفاده را Pin می‌کند. اگر Procedure تغییر یا حذف شد، هشدار Dependency را بررسی کنید، Mapping را اصلاح و تست کنید و در صورت نیاز نسخه جدید Web Service را Commit کنید.

از پنل Test Web Services برای آزمایش Stage استفاده کنید. ورودی‌ها را وارد کنید، تنظیم Auth آزمایشی را انتخاب کنید و پاسخ و جزئیات اجرا را بررسی کنید. تست، سرویس را در Production منتشر نمی‌کند.

## ۹. Java Modules و Java Packages

Java Module یک کلاس Java نوشته‌شده توسط کاربر است که برای یک درخواست اجرا می‌شود. کلاس باید از `JaliModule` ارث‌بری کند و متد `execute(JaliContext context)` را پیاده‌سازی کند. Runtime، Context همان درخواست و فیلدهای final زیر را در اختیار کلاس قرار می‌دهد:

- `JALI_CONTEXT`: اطلاعات درخواست فعلی؛
- `REQUEST_TOKEN`: Token نشست دریافتی از درخواست (در درخواست بدون Token خالی است).

ساختار اصلی کلاس و Importهای لازم توسط Editor/Runtime مدیریت و هنگام Commit اعتبارسنجی می‌شود. قرارداد کلاس پایه را حذف نکنید. برای SQL از `JaliUtils` و برای فایل‌ها از helperهای آن استفاده کنید؛ اتصال JDBC مستقل یا نوشتن مستقیم در فایل‌سیستم میزبان نسازید.

Java Package کتابخانه سورس Java نسخه‌بندی‌شده و مختص پروژه است که Module یا Hook می‌تواند از آن استفاده کند. Package declaration و ساختار پوشه را هماهنگ نگه دارید و نسخه Package را در تنظیمات Module Pin کنید.

### ساختار اجباری Java Module

Editor، Importها و اسکلت لازم را فراهم می‌کند. نام کلاس باید با نام Module یکی باشد، Constructor باید `JaliContext` را به `super(context)` بدهد و Runtime متد `execute` را اجرا می‌کند. فیلدهای `REQUEST_TOKEN` و `JALI_CONTEXT` از کلاس پایه به ارث می‌رسند و final و مخصوص همان درخواست هستند. شکل ساده کلاس:

```java
package io.jali.project.modules;

import io.jali.utils.JaliContext;
import io.jali.utils.JaliModule;
import io.jali.utils.JaliUtils;

public final class GetCustomer extends JaliModule {
    // >>> JALI:GENERATED QUERY - DO NOT EDIT
    public static final String Query = "SELECT CustomerId, DisplayName FROM dbo.Customers WHERE CustomerId = #customerId";
    // <<< JALI:GENERATED QUERY

    public GetCustomer(JaliContext context) {
        super(context);
    }

    @Override
    public Object execute(JaliContext context) throws Exception {
        int customerId = context.inputInt("customerId");
        return JaliUtils.runQuery(Query);
    }
}
```

ورودی `customerId` باید در پنل ورودی‌های Module تعریف شود. بلوک Query تولیدشده توسط UI یک قرارداد فقط‌خواندنی است؛ به‌جای ویرایش آن، متن SQL را در فیلد Query پنل تغییر دهید. Validator حذف Importها و ساختار اجباری کلاس و ساخت SQL ناامن را رد می‌کند.

### متدهای درخواست در `JaliContext`

`JaliContext` هنگام اجرای `execute` به Module داده می‌شود و شیء دائمی برنامه نیست. متدهای عمومی قابل استفاده در کد کاربر:

| متد | کاربرد |
|---|---|
| `projectCode()` / `environment()` | کد پروژه و محیط `STAGE` یا `PRODUCTION`. |
| `requestMethod()` / `requestPath()` | متد HTTP و مسیر Endpoint. |
| `requestToken()` | Token درخواست فعلی؛ در صورت نیاز می‌توان از فیلد ارث‌رسیده `REQUEST_TOKEN` استفاده کرد. |
| `hookName()` | نام Hook در صورتی که درخواست مربوط به Hook باشد. |
| `input(name)` | ورودی تعریف‌شده به‌صورت Object. |
| `inputString(name)` / `inputInt(name)` / `inputLong(name)` / `inputBoolean(name)` | خواندن ورودی با نوع Java مشخص؛ مقدار عددی نامعتبر می‌تواند خطای تبدیل ایجاد کند. |
| `inputs()` | Map فقط‌خواندنی ورودی‌های تعریف‌شده و اعتبارسنجی‌شده. |
| `body()` | Map فقط‌خواندنی Body درخواست JSON. |
| `urlParameters()` | Map فقط‌خواندنی Query URL؛ هر کلید می‌تواند چند مقدار داشته باشد. |
| `rawBody()` | کپی بایت‌های خام درخواست؛ برای Endpoint آپلود فایل باینری. |
| `pageContext()` | Context صفحه در Page Hook. |
| `applicationBasePath()` | مسیر پایه Context فعلی برنامه. |
| `pageHtml()` / `setPageHtml(html)` | خواندن یا جایگزینی HTML در Hook مجوزدهی صفحه. |
| `disableElement(accessCode)` / `disabledAccessCodes()` | علامت‌گذاری Access Code برای حذف از پاسخ صفحه و مشاهده کدهای علامت‌گذاری‌شده در همین درخواست. |

متدهای `database()` و `writableDirectory()` داخلی موتور هستند و API عمومی Module محسوب نمی‌شوند. برای SQL از `JaliUtils.runQuery` و `runUpdate` و برای فایل از Helperهای writable استفاده کنید. `JaliContext` یا Token را در فیلد static یا Job پس‌زمینه نگه ندارید.

### قانون Query پارامتری

مقدار ورودی کاربر نباید با الحاق رشته به SQL تبدیل شود. `#inputName` پارامتر نام‌دار ورودی Jali است و `?` پارامتر ترتیبی است که از آرگومان متد می‌آید. Jali مقدارها را از مسیر JDBC PreparedStatement Bind می‌کند.

```java
String sql = "SELECT id, displayName FROM dbo.Users WHERE id = #id";
return JaliUtils.runQuery(sql);
```

```java
String sql = "UPDATE dbo.Users SET lastSeenAt = ? WHERE id = #id";
int updated = JaliUtils.runUpdate(sql, JaliUtils.now());
```

ورودی `id` از JaliContext فعلی bind می‌شود. SQL را با چیزی شبیه `"..." + context.inputString("id") + "..."` نسازید.

## ۱۰. مرجع Java `JaliUtils`

Import: `io.jali.utils.JaliUtils`. Runtime هنگام اجرای Module یک Context مربوط به همان درخواست را bind می‌کند؛ استفاده از helperهای وابسته به درخواست خارج از اجرای Module یا Hook معتبر نیست.

### درخواست و Endpoint

| متد | کاربرد |
|---|---|
| `bind(context)` | Scope داخلی موتور برای bind کردن JaliContext به Thread فعلی و برگرداندن Scope برای پاک‌سازی/بازیابی آن؛ در کد Module کاربر نباید فراخوانی شود. |
| `createEndpoint(method, path)` | ساخت descriptor معتبر Endpoint؛ ثبت Route همچنان در کنترل پنل Web Services است. |
| `parseBody()` | بدنه JSON درخواست فعلی را به‌صورت Map برمی‌گرداند. |
| `parseUrl()` | پارامترهای Query URL را به شکل `Map<String, List<String>>` می‌دهد. |
| `isMethod(method)` | بررسی متد HTTP فعلی. |
| `requestMethod()` | دریافت متد HTTP فعلی. |
| `requestPath()` | دریافت مسیر درخواست فعلی. |
| `requestToken()` | دریافت Token نشست درخواست. |
| `input(name)` | دریافت ورودی تعریف‌شده و اعتبارسنجی‌شده. |
| `pageContext()` | Context صفحه هنگام اجرای Hook مجوزدهی صفحه. |
| `pageHtml()` / `setPageHtml(html)` | خواندن یا جایگزینی HTML در Hook صفحه. |
| `disableElement(accessCode)` | علامت‌گذاری Access Code برای حذف از پاسخ HTML فعلی. |
| `now()` | زمان فعلی به شکل `java.sql.Timestamp`. |

### توابع پایگاه داده

| متد | خروجی | کاربرد |
|---|---|---|
| `runQuery(sql, parameters...)` | `List<Map<String,Object>>` | اجرای Query یا Stored Procedure و برگرداندن اولین Result Set در محیط فعلی. |
| `runUpdate(sql, parameters...)` | `int` | اجرای دستور پارامتری داده و بازگرداندن تعداد ردیف‌های تغییرکرده. |

Placeholderهای `?` و `#inputName` پشتیبانی می‌شوند. تعداد مقادیر ترتیبی باید با `?`ها برابر باشد و نام پارامترهای `#` باید در ورودی‌های تعریف‌شده وجود داشته باشد.

### توابع فایل در writable

تمام مسیرها نسبت به پوشه writable پروژه و محیط فعلی هستند. مسیر مطلق، `/` ابتدایی، `..` و symbolic link مجاز نیست.

| متد | کاربرد |
|---|---|
| `createFile(path, String/byte[])` | ایجاد فایل جدید؛ اگر وجود داشته باشد خطا می‌دهد. |
| `saveFile(path, String/byte[])` | ایجاد یا جایگزینی فایل. |
| `modifyFile(path, String)` | جایگزینی محتوای فایل موجود. |
| `readFile(path)` | خواندن فایل به شکل byte (حداکثر ۱۶ مگابایت). |
| `readTextFile(path)` | خواندن متن UTF-8. |
| `createDirectory(path)` | ساخت پوشه و والدهای لازم. |
| `fileExists(path)` | بررسی وجود فایل معمولی. |
| `deleteFile(path)` | حذف یک فایل؛ حذف بازگشتی پوشه انجام نمی‌دهد. |
| `listFiles(path)` | فهرست مستقیم فایل‌ها و پوشه‌های یک مسیر writable. |
| `fileSize(path)` | اندازه فایل. |
| `saveRequestBodyAsFile(path)` | ذخیره بایت‌های خام Body درخواست. |
| `storeUploadedFile(path)` | ذخیره Body خام و بازگرداندن URL قابل استفاده در مرورگر. |
| `rawRequestBody()` | دریافت کپی بایت‌های خام درخواست. |
| `fileUrl(path)` / `getFileUrl(path)` | URL فایل در Context پروژه/محیط فعلی. |
| `imageUrl(path)` | نام مستعار برای استفاده در `src` تصویر. |
| `downloadUrl(path)` | URLی که فایل را به‌شکل Download درخواست می‌کند. |
| `applicationBasePath()` | مسیر پایه محیط و Context فعلی. |
| `projectCode()` | کد پروژه فعلی. |
| `environment()` | محیط `STAGE` یا `PRODUCTION` درخواست فعلی. |

### نمونه دریافت تصویر

در یک Java endpoint می‌توان فایل باینری را در Body دریافت کرد. نام فایل را از یک ورودی URL مانند `fileName` گرفته و در writable ذخیره کنید:

```java
String fileName = JALI_CONTEXT.inputString("fileName");
String publicUrl = JaliUtils.storeUploadedFile("products/" + fileName);
return Map.of("imageUrl", publicUrl);
```

نام و پسوند فایل و مجوز کاربر را در منطق برنامه اعتبارسنجی کنید. Path jail از خروج به فایل‌سیستم میزبان جلوگیری می‌کند اما جایگزین کنترل مجوز تجاری برای آپلود نیست.

## ۱۱. مرجع JavaScript `JaliUtils`

Runtime مرورگر فایل `/assets/jali/jali-utils.js` را پیش از اجرای اسکریپت‌های کاربر وارد می‌کند. شیء `globalThis.JaliUtils` در دسترس است. برای Web Serviceهای فعال و Enabled نیز توابع global تولید می‌شوند.

### توابع خودکار Web Service

برای هر سرویس فعال، تابعی به نام `call_<ServiceName>` ایجاد می‌شود. نام‌های نامعتبر به underscore تبدیل می‌شوند و در صورت تداخل، پسوند عددی می‌گیرند. تابع یک Object شامل مقادیر ورودی با نام‌های تعریف‌شده می‌گیرد و JSON پاسخ را برمی‌گرداند.

```javascript
const result = await call_GetCustomer({ customerId: 42 });
```

روش جایگزین:

```javascript
const result = await JaliUtils.callService('GetCustomer', { customerId: 42 });
const definitions = JaliUtils.webServiceDefinitions; // metadata read-only
console.log(JaliUtils.projectCode, JaliUtils.environment, JaliUtils.basePath);
```

برای GET و DELETE ورودی‌ها در Query URL قرار می‌گیرند. ورودی‌های BODY در POST/PUT/PATCH به شکل JSON ارسال می‌شوند. ورودی Required قبل از ارسال بررسی می‌شود. خطای HTTP باعث Reject شدن Promise با `JaliApiError` شامل `status` و `payload` می‌شود.

فقط سرویس‌های Active و Enabled در محیط فعلی Wrapper دارند. Draft و سرویس غیرفعال تابع global ایجاد نمی‌کند.

### Data Store سمت مرورگر

`JaliUtils.dataStore` یک facade کوچک روی localStorage مرورگر است. برای Cart، فیلترهای ذخیره‌شده، وضعیت رابط کاربری و لیست‌های کوچک محلی مناسب است. این ابزار SQL Server نیست، بین کاربران یا دستگاه‌ها Sync نمی‌شود، Constraint رابطه‌ای ندارد و محدودیت فضای مرورگر را دارد.

```javascript
const db = JaliUtils.dataStore;
db.createTable('pendingCart');
db.insert('pendingCart', { productId: 7, quantity: 2 });
const rows = db.select('pendingCart', { productId: 7 });
db.update('pendingCart', { productId: 7 }, { quantity: 3 });
db.delete('pendingCart', { productId: 7 });
```

متدها: `createTable`، `tables`، `insert`، `select`، `update`، `delete`، `first`، `count`، `clearTable` و `dropTable`. `createTable` در صورت تکراری بودن نام، `false` می‌دهد. `insert` یک Object یا آرایه‌ای از Objectها می‌پذیرد، در صورت نبودن `id` شناسه افزایشی اختصاص می‌دهد و ردیف درج‌شده را برمی‌گرداند. متدهای `select`، `first`، `count`، `update` و `delete` فیلتر اختیاری دارند: بدون فیلتر همه ردیف‌ها انتخاب می‌شوند؛ مقدار ساده با `id` مقایسه می‌شود؛ Object فقط propertyهای ذکرشده را با برابری دقیق مقایسه می‌کند؛ و Function روی نسخه کپی‌شده هر ردیف اجرا می‌شود و باید true/false برگرداند. `update` تغییرات را با هر ردیف منطبق merge می‌کند و تعداد ردیف‌های تغییرکرده را می‌دهد؛ `delete` تعداد حذف‌شده‌ها را می‌دهد؛ `clearTable` تعداد قبلی ردیف‌ها را می‌دهد؛ `dropTable` نشان می‌دهد جدول وجود داشته است یا نه. Aliasهای `JaliUtils.localDB` و `JaliUtils.dataStorage` نیز همین Data Store هستند.

### توابع API مرورگر

| متد | کاربرد |
|---|---|
| `JaliUtils.getInfoFromApi(url, options)` | فراخوانی API هم‌مبدأ نسبت به Context پروژه و بازگرداندن JSON. |
| `JaliUtils.callService(name, inputs)` | فراخوانی Web Service فعال با نام تعریف‌شده. |
| `JaliUtils.webServices` | Map توابع سرویس‌ها بر اساس نام سرویس. |
| `JaliUtils.webServiceDefinitions` | متادیتای فقط‌خواندنی سرویس‌های فعال و ورودی‌هایشان. |
| `JaliUtils.projectCode`، `environment` و `basePath` | کد پروژه، محیط فعلی و مسیر پایه برنامه را نشان می‌دهند. |
| `JaliUtils.JaliApiError` | کلاس خطای API؛ ویژگی‌های `status` و `payload` را برای بررسی خطا ارائه می‌کند. |

### توابع فایل در مرورگر

مسیر فایل باید نسبت به پوشه `writable/` باشد و نباید شامل پیشوند `writable/` باشد.

```javascript
const upload = await JaliUtils.uploadFile(file, 'products/photo.png');
const imageSrc = JaliUtils.imageUrl('products/photo.png');
await JaliUtils.downloadFile('receipts/order-123.pdf');
const blob = await JaliUtils.retrieveFileByAddress('products/photo.png');
```

متدها: `uploadFile(file, relativePath, options)`، `downloadFile(path, fileName)`، `retrieveFileByAddress(pathOrUrl)`، `getFileUrl(path)`، `fileUrl(path)`، `imageUrl(path)`، `downloadUrl(path)` و `getInfoFromApi(url, options)`. فایل ورودی Upload باید `File` یا `Blob` باشد. گزینه `{ overwrite: true }` فایل موجود را جایگزین می‌کند. سقف فعلی Upload برابر ۱۶ مگابایت است. `imageUrl()` برای `img src` و `downloadUrl()` برای Download مناسب است. `retrieveFileByAddress()` یک Blob برمی‌گرداند.

## ۱۲. File Explorer و writable

File Explorer فایل‌ها و پوشه‌های پروژه را بدون نمایش مسیر مطلق سیستم‌عامل نشان می‌دهد. محل قابل مدیریت کاربر `writable/` است. ایجاد پوشه، Upload، Rename و Delete فقط در محدوده writable مجاز است؛ فایل‌های سیستمی و نسخه‌های Artifact از این طریق قابل تغییر نیستند.

در کد مرورگر از helperهای JavaScript و در Java از helperهای JaliUtils استفاده کنید. مسیری مانند `products/photo.png` توسط Jali به پروژه و محیط درست نگاشت می‌شود. مسیر OS نسازید و از Java File/Files/Path برای دور زدن محدودیت helper استفاده نکنید.

## ۱۳. چرخه درخواست و Runtime

درخواست معمول یک صفحه به‌طور کلی این مراحل را طی می‌کند:

۱. Listener، Context پروژه و محیط را تشخیص می‌دهد.
۲. نسخه فعال Page و وابستگی‌های آن پیدا می‌شوند.
۳. Tagهای سفارشی و فایل‌های helper پروژه پردازش می‌شوند.
۴. Hook مجوز صفحه می‌تواند Token درخواست را بررسی و تصمیم‌های Access Code را تغییر دهد.
۵. ویژگی‌های داخلی کنترل دسترسی حذف و عناصر غیرمجاز پیش از ارسال HTML فیلتر می‌شوند.
۶. JavaScript مرورگر با JaliUtils و Wrapperهای سرویس اجرا می‌شود.
۷. فراخوانی APIها نسبت به Context محیط پروژه Route می‌شود.

Java Module با JaliContext مخصوص همان درخواست اجرا می‌شود. Context پس از پایان اجرا پاک می‌شود؛ آن را در فیلد static یا Thread پس‌زمینه نگه ندارید.

## ۱۴. صفحات خطا، Global Variables و تنظیمات

تنظیمات صفحه خطا و متغیرهای سراسری پروژه از Artifactهای Page/Component جدا هستند، مگر آنکه یک ماژول مشخص آن‌ها را نسخه‌بندی کند. مقدار Global Variable جایگزینی متنی است؛ نام یکتا انتخاب کنید و Secret را در متغیری قرار ندهید که وارد HTML/CSS/JavaScript مرورگر می‌شود.

## ۱۵. جستجو، مستندات و تنظیمات Workbench

نوار Search/Command برای جابه‌جایی بین بخش‌ها و جستجوی Artifactها، متادیتای SQL، متن سورس و مستنداتی است که کاربر مجوز خواندن آن‌ها را دارد. نتیجه جستجو به‌تنهایی مجوز دسترسی ایجاد نمی‌کند؛ باز کردن آیتم همچنان از API دارای Authentication و Authorization عبور می‌کند.

بخش Documentation دو قسمت دارد:

۱. **Jali Ecosystem**: همین راهنما و مرجع توابع و گردش‌کارها.
۲. **Project Documentation**: گزارش ساخته‌شده از متادیتای پروژه، ساختار دیتابیس و تاریخچه نسخه‌ها. این گزارش ساختار Objectها، Purpose، Commit Message، نویسنده، زمان و روابط وابستگی را نشان می‌دهد و خودش Artifactها را تغییر نمی‌دهد.

تغییرات Jali Engine Settings فقط برای مدیر اصلی محلی در دسترس است. در Appearance می‌توانید Dark/Light، پنج رنگ آبی/نارنجی/بنفش/سبز/فیروزه‌ای، مقیاس فونت، سمت نوار پیمایش و زبان را انتخاب کنید؛ این ترجیحات فوراً در مرورگر ذخیره و اعمال می‌شوند. تنظیمات سرور در `config/panel.properties` یا `config/security.properties` ذخیره می‌شوند. پورت پنل باید با پورت Stage یا Production هیچ پروژه فعال یکسان نباشد و تغییر آن به Restart نیاز دارد. Bind Address پنل عمداً Loopback-only و فقط‌خواندنی است؛ Bind Address Listenerهای Production قابل تنظیم است. گزینه‌ای که **Restart Required** دارد فوراً در فایل ذخیره می‌شود، اما Listener یا Worker در حال اجرا تا راه‌اندازی مجدد مقدار قبلی را نگه می‌دارد. Rate Limit ورود به‌صورت پویا خوانده می‌شود و طول عمر Session برای نشست‌های جدید اعمال می‌شود. HTTPS Listener، تنظیمات CORS و Rate Limit عمومی تا زمانی که اجرای واقعی آن‌ها در Backend وجود نداشته باشد، به‌عنوان کنترل قابل‌ویرایش نمایش داده نمی‌شوند.

## ۱۶. قواعد امنیت و توسعه

- Secret را در URL، سورس، Commit Message، Purpose، localStorage یا مستندات تولیدشده قرار ندهید.
- برای SQL از پارامتر Prepared Statement استفاده کنید؛ ورودی درخواست را به متن SQL الحاق نکنید.
- برای فایل پروژه از JaliUtils استفاده کنید و مسیر مطلق سرور را منتشر نکنید.
- کنترل مرورگر کافی نیست؛ Authentication و Authorization سمت سرور اجباری است.
- Context و Token درخواست Java را در محدوده همان درخواست نگه دارید.
- نوع، اندازه، نام و مالکیت فایل Uploadشده را در منطق برنامه نیز اعتبارسنجی کنید.
- Stage و Production دیتابیس و پوشه writable جدا دارند؛ هنگام عیب‌یابی محیط را مشخص کنید.
- نسخه Commitشده را تغییرناپذیر فرض کنید و هشدار Dependency را بررسی کنید.
- پوشه نسخه Commitشده را مستقیماً دستکاری نکنید.

## ۱۷. گردش‌کار پیشنهادی توسعه‌دهنده

۱. قبل از تغییر یک بخش ناآشنا، Purpose پروژه و Project Documentation را بخوانید.
۲. قبل از ساخت Artifact جدید، در Workspace Search جستجو کنید.
۳. نسخه فعال و Dependencyها را در JaliVC بررسی کنید.
۴. کوچک‌ترین تغییر منسجم را در Stage انجام دهید.
۵. رفتار Page، API یا SQL را در Stage تست کنید.
۶. با Commit Message روشن و Purpose کامل Commit کنید.
۷. وابستگی‌های تغییرکرده و هشدارهای قرمز را بازبینی کنید.
۸. نتیجه Stage را با سطح دسترسی کاربر موردنظر بررسی کنید.
۹. فقط نسخه‌های تأییدشده را Promote کنید و Log انتشار Production را ببینید.

## ۱۸. عیب‌یابی

| مشکل | بررسی اولیه |
|---|---|
| `401 Unauthorized` | دوباره وارد شوید و اعتبار/انقضای Cookie نشست را بررسی کنید. |
| `403 Forbidden` | عضویت کاربر در پروژه و مجوز لازم را بررسی کنید. |
| Wrapper به نام `call_*` وجود ندارد | سرویس باید Commit، Active و Enabled باشد و در محیط فعلی وجود داشته باشد. |
| Web Service درخواست را رد می‌کند | نام، نوع، Source، Required و متد HTTP را با قرارداد سرویس تطبیق دهید. |
| خطای ورودی نام‌دار Java | نام `#input` و تعریف ورودی در UI Module را بررسی کنید. |
| خطای SQL Parameter | تعداد `?`ها را با آرگومان‌ها و `#name`ها را با ورودی‌های تعریف‌شده تطبیق دهید. |
| مسیر فایل رد می‌شود | مسیر نسبی داخل writable بدهید؛ `/` ابتدایی، `..` و backslash را حذف کنید. |
| تصویر نمایش داده نمی‌شود | آپلود در همان پروژه/محیط را بررسی کنید و از `JaliUtils.imageUrl('folder/name.ext')` استفاده کنید. |
| Artifact وابسته قرمز است | تاریخچه و نسخه دقیق Dependency Pin‌شده را مشاهده کنید. |
| تغییر Stage در Production دیده نمی‌شود | بررسی کنید همان نسخه Stage با موفقیت Promote شده باشد. |
| تنظیمات Restart Required نشان می‌دهد | مقدار در فایل تنظیمات ذخیره شده است؛ برای اثر Listener/Bind باید Jali restart شود. |

## ۱۹. نقشه سورس برای توسعه‌دهندگان خود Jali

| مسیر سورس | مسئولیت |
|---|---|
| `io.jali.JaliApplication` | ساخت و ثبت Subsystemهای برنامه. |
| `io.jali.core.Core` | Listener مشترک HTTP، Configuration و چرخه عمر Subsystemها. |
| `io.jali.config.Configuration` | خواندن/نوشتن `panel.properties` و `security.properties`. |
| `io.jali.config.SettingsApi` | API امن تنظیمات برای مدیر اصلی محلی. |
| `io.jali.authentication.Authentication` | Login، Token نشست و Middleware احراز هویت. |
| `io.jali.authorization.Authorization` | عضویت پروژه و بررسی Permissionها. |
| `io.jali.projects.Projects` | Registry پروژه، Context و مسیرهای ذخیره‌سازی. |
| `io.jali.projects.ProjectFiles` | APIهای File Explorer و عملیات writable. |
| `io.jali.artifacts.ArtifactStore` | ذخیره نسخه‌های تغییرناپذیر Artifact در فایل‌سیستم. |
| `io.jali.artifacts.VersionControl` | API تاریخچه و Versionهای JaliVC. |
| `io.jali.artifacts.DependencyGraph` | گراف وابستگی و وضعیت تعارض/بازبینی. |
| `io.jali.database.ProjectDatabaseExplorer` | اطلاعات Schema، Object و Columnهای دیتابیس. |
| `io.jali.database.DatabaseWorkbench` | اجرای SQL و APIهای Workbench دیتابیس. |
| `io.jali.database.DatabaseStageDesigner` | طراحی Objectهای SQL در Stage و نسخه‌بندی. |
| `io.jali.webservices.WebServices` | Easy Web Service، Java Module، Hook و Runtime سرویس‌ها. |
| `io.jali.runtime.StageRuntime` | مسیریابی درخواست پروژه Stage/Production و اجرای صفحه. |
| `io.jali.utils.JaliUtils` | توابع Java برای Request، SQL و فایل‌های writable. |
| `io.jali.utils.JaliContext` | ورودی‌ها، Body، URL، دیتابیس و Context فایل همان درخواست. |
| `io.jali.utils.JaliModule` | کلاس پایه Java Moduleهای کاربر. |
| `assets/jali/jali-utils.js` | Wrapper سرویس‌ها، Data Store محلی و توابع فایل/API مرورگر. |
| `assets/workbench/app.js` | Shell مرورگر و Viewهای Workbench. |
| `assets/workbench/styles.css` | چیدمان، Theme و ظاهر Workbench. |
