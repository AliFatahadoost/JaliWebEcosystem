# Jali admin Workbench roadmap

This plan follows the existing Jali Web Ecosystem Workbench on `main` at `1d43c122`. The admin interface uses semantic HTML, CSS, Tailwind CSS and vanilla JavaScript. The engine uses Java 17+, the JDK HTTP server, Maven, Jackson, JDBC with HikariCP, and Microsoft SQL Server with T-SQL migrations.

## Panels and access

| Surface | Audience | Scope |
| --- | --- | --- |
| Installation | Local installer | Configure SQL Server, review and apply System Database migrations, create the local main administrator, and complete installation. |
| Administration | Local main administrator | Users & Access, roles, project permissions, Security, Engine Settings, Servers, and Server Logs. |
| Developer Workbench | Database-backed developer accounts | Assigned projects and authorized Stage and Production features. Developers can change their own password. |
| Project user experience | Users of each Jali project | A separate project Page built in the UI Builder, with its own identity and authorization design when needed. |

The engine serves the Workbench UI and management APIs on its loopback listener. It runs project Stage and Production on separately configured listeners and databases. The System Database contains platform identities, permissions, sessions, migration history, and project metadata.

## Local development

Install JDK 17 or newer, Maven, Node.js with npm, and Microsoft SQL Server. Run the following from the repository root. Regenerate the stylesheet after editing `JaliWebEcosystem/frontend/admin.css`. Maven packages the compiled CSS with the other classpath resources.

```sh
npm --prefix JaliWebEcosystem ci
npm --prefix JaliWebEcosystem run build:admin-css
mvn -f JaliWebEcosystem/pom.xml clean package
java -jar JaliWebEcosystem/target/jali.jar --home /path/to/jali-home
```

Open `http://127.0.0.1:9090/` from the machine where the engine is running. Connect the installer to a dedicated local System Database and complete its four steps. Keep the chosen Jali home and database credentials outside the Git checkout.

This Cloud desktop has a local SQL Server instance on `127.0.0.1:1433`. Its `JaliSystemDB` was initialized through the web wizard with 11 migrations. The local launcher is `~/.local/bin/jali-local`. Use `status` to check the engine and `build` followed by `restart` to rebuild from `Desktop/jali` and load changes. Its configuration and credentials are under `~/.local/state/jali-dev`.

## Admin delivery checklist

1. **Existing entry points**
   - [x] Keep the Workbench shell and route aliases wired through `WorkbenchResources.java`.
   - [x] Use backend-confirmed identity for navigation and admin entry points. The Workbench checks `/api/auth/me` on startup.
   - [ ] Cover setup incomplete, signed out, expired session, mandatory password change, and access denied.
2. **Users & Access**
   - [ ] Show developer accounts with active state, project access, and focused search and filtering.
   - [ ] Exercise create, edit, temporary-password reset, and deactivate workflows using `/api/admin/users`.
   - [ ] Show the exact project and grants in project permission dialogs. Verify role presets and per-project overrides through `/api/admin/access/roles` and `/api/admin/projects/{projectCode}/members`.
   - [ ] Confirm privileged changes and show the actual server response. Preserve the affected account's history when deactivating it.
3. **Security, Settings, and Logs**
   - [x] Surface the configured session lifetime, login throttling, IP policy, and restart requirements from `/api/settings`.
   - [ ] Show the configured management and project listeners. Label reachability separately when there is measured data.
   - [ ] Distinguish diagnostic Server Logs from audit events. Tie any future installation-wide audit viewer to an authorized, filtered API.
   - [ ] Exercise loading, empty, missing-configuration, permission, and restart-required states. Verify keyboard navigation and Persian/English layout.
4. **Server enforcement**
   - [x] Keep the management listener on loopback with Host validation and admin checks on protected APIs.
   - [x] Validate the browser request origin for management writes and require JSON for login and settings updates.
   - [x] Revoke local administrator sessions on password changes.
   - [ ] Verify project permissions, rate limits, and authorization on individual write routes across role changes.
   - [ ] Check that settings and access changes produce redacted audit events. Keep passwords and session tokens out of browser storage and logs.
   - [ ] Review password policy, MFA, privileged reauthentication, and audit retention before production use.
5. **Release verification**
   - [x] Compile the generated CSS and Maven JAR from the local checkout.
   - [x] Run the local installer on the dedicated local SQL Server database.
   - [ ] Verify a project-scoped developer in addition to the main administrator.
   - [x] Verify admin sign-in and sign-out, anonymous access denial, developer accounts and roles views, keyboard dialog behavior, mobile layout, settings save, and server logs.
   - [x] Verify that changing the admin password invalidates two existing sessions and permits a fresh sign-in with the new password.
   - [ ] Test project grants before and after role changes and verify that failed writes preserve data.
   - [ ] Limit the initial rollout to the local admin use case. Remote management would require its own design and review of identity, TLS, routing, and network policy.

## Project workflow in Jali

1. Create a project and configure its separate Stage and Production contexts and databases.
2. Create or edit Pages, Components, SQL objects, Web Services, Java Modules, or shared libraries in Stage.
3. Commit each artifact with a message and purpose. Jali stores its immutable version and dependency pins.
4. Activate and test the Stage version. Review dependency alerts, project permissions, and any planned database changes.
5. Explicitly promote the reviewed version to Production and check deployment, migration, and project audit logs.

The Workbench's own HTML, CSS, JavaScript, and Java server changes follow the repository build above. The Stage-to-Production workflow applies to artifacts created inside Jali projects.

## Resources

- Jali roles, permissions, settings, and artifact workflow. [English handbook](JaliWebEcosystem/src/main/resources/assets/docs/jali-ecosystem.en.md) · [Persian handbook](JaliWebEcosystem/src/main/resources/assets/docs/jali-ecosystem.fa.md)
- Frontend toolchain. [Tailwind CLI guide](https://tailwindcss.com/docs/installation/tailwind-cli) · [MDN web development guides](https://developer.mozilla.org/en-US/docs/Learn_web_development)
- Accessible forms, tables, dialogs, and navigation. [WAI Authoring Practices Guide](https://www.w3.org/WAI/ARIA/apg/)
- Security acceptance criteria. [OWASP ASVS](https://github.com/OWASP/ASVS) · [CSRF prevention guide](https://github.com/OWASP/CheatSheetSeries/blob/master/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.md) · [Authorization guide](https://github.com/OWASP/CheatSheetSeries/blob/master/cheatsheets/Authorization_Cheat_Sheet.md)
- Repeatable browser checks and local SQL Server setup. [Playwright](https://playwright.dev/docs/intro) · [SQL Server container quickstart](https://learn.microsoft.com/en-us/sql/linux/quickstart-install-connect-docker)
