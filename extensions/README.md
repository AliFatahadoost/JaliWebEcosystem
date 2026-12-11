# Jali Workbench add-ons

These add-ons run alongside a built Jali engine. Build the original engine as usual, then follow the [Workbench launcher guide](jali-workbench/LAUNCHER.md) to open the bilingual handbook and explorer fixes in the app. The launcher keeps the selected JAR intact.

Build and test the standalone Java 17 MCP server from the checkout root.

```powershell
mvn -f extensions/jali-mcp/pom.xml clean package
node extensions/jali-mcp/tests/smoke.mjs
```

See the MCP section of the [English handbook](jali-workbench/handbook/jali-workbench-guide.en.md) or the [Persian handbook](jali-workbench/handbook/jali-workbench-guide.fa.md) for policy profiles, account scope, and client setup.

See [HTTP and HTTPS for Jali Workbench](jali-transport/README.md) for listener modes, certificate locations, and HTTPS client setup.

# افزونه‌های Jali Workbench

برای باز کردن مستندات فارسی و انگلیسی و فعال شدن اصلاحات کاوشگر، [راهنمای اجرای Workbench](jali-workbench/LAUNCHER.md) را بخوانید. برای راه‌اندازی MCP و تعیین دسترسی ابزارها و پروژه‌ها، بخش MCP در [مستندات فارسی](jali-workbench/handbook/jali-workbench-guide.fa.md) را دنبال کنید.
