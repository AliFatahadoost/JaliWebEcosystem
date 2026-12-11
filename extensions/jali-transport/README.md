# HTTP and HTTPS for Jali Workbench

The Workbench, IDE, management APIs, and Stage preview share one browser origin. The transport add-on can serve that origin over HTTP, HTTPS, or both. The checked-in engine serves the private backend over HTTP on IPv4 loopback. Put the engine and the transport on the same host and point clients at the transport ports.

| Mode | Default client URLs | Certificate needed |
| --- | --- | --- |
| `http` | `http://127.0.0.1:9090/` | No |
| `https` | `https://127.0.0.1:9443/` | Yes |
| `both` | `http://127.0.0.1:9090/` and `https://127.0.0.1:9443/` | Yes |

HTTPS-only mode leaves the client HTTP port unbound. The private engine port still serves local HTTP. Both modes use distinct browser sessions for plain HTTP and HTTPS. Browser storage, including drafts, is scoped by origin. Export a draft before switching origins if you need it in both.

## Set up the engine

For ordinary local development over HTTP, use the [Workbench launcher](../jali-workbench/LAUNCHER.md) directly on port 9090. A key is unnecessary.

To use the transport, set the following in the private Jali home's `config/panel.properties` and start Jali using the Workbench launcher. Replace existing entries for those keys. The transport's backend port and the active client ports must differ.

```properties
port=19090
bindAddress=127.0.0.1
```

Build the add-on if running from source.

```powershell
mvn -f extensions/jali-transport/pom.xml clean package
```

In another PowerShell session, start the transport. Supply only the path to the server certificate and key bundled in a PKCS#12 file. The launcher prompts for its password, or reads it from the process environment variable `JALI_TLS_STORE_PASSWORD`.

```powershell
pwsh -NoProfile -File ./extensions/jali-transport/Start-JaliTransport.ps1 `
  -Mode https -Keystore 'C:\private\jali-tls\workbench.p12'
```

Select `-Mode both` to enable both listeners. Use `-UpstreamPort`, `-HttpPort`, or `-HttpsPort` to change the corresponding port. Stop the transport with Ctrl+C and restart it after replacing the certificate or changing mode.

## Certificates and server access

Keep keystores outside the checkout and grant read access to the OS account running the transport. Use a certificate valid for the loopback name or address used by the client, such as `localhost` or `127.0.0.1`. For remote server administration, use a private CA trusted by the browser and an SSH local tunnel to the server's loopback TLS port.

```sh
ssh -N -L 127.0.0.1:9443:127.0.0.1:9443 operator@example-server
```

Visit `https://127.0.0.1:9443/` through the tunnel. Keep the engine's private port inside the server host and avoid forwarding it. Jali's owner and installer remain loopback management surfaces. Published project listeners and their ports are separate from this add-on.

If your CA supplied PEM files, combine the leaf certificate and key into PKCS#12 and include any intermediate chain. The export tool prompts for a password.

```sh
openssl pkcs12 -export -in workbench.crt -inkey workbench.key -certfile intermediates.pem -out workbench.p12
```

Omit `-certfile` when there is no intermediate certificate. Store the output in a private directory. Set the CA trust on clients before connecting.

## MCP over HTTPS

Set the private MCP profile's `baseUrl` to the transport origin, for example `https://127.0.0.1:9443`. For the PowerShell client launcher, add `-Https` and specify `-PanelPort` if you chose a custom port. The system and Java trust stores must trust the signing CA. When using a separate Java trust store, supply `-Djavax.net.ssl.trustStore=<private trust-store path>` before `-jar` in the MCP client command. The profile's tool and project policy still applies.

## اجرای HTTPS برای محیط کار جالی

برای کار محلی بدون گواهی، راه‌انداز اصلی Workbench را روی HTTP اجرا کنید. برای افزودن HTTPS، موتور جالی را روی درگاه خصوصی حلقهٔ محلی، مثلاً `127.0.0.1:19090` اجرا کنید و سپس افزونهٔ انتقال را در ترمینال دوم راه بیندازید. در حالت `https` افزونه درگاه HTTP سمت کاربر را باز نمی‌کند. در حالت `both` هر دو نشانی قابل استفاده‌اند. درگاه خصوصی موتور را از طریق شبکه یا تونل در دسترس قرار ندهید.

گواهی و کلید خصوصی را در فایل PKCS#12 خارج از مخزن نگه دارید. مسیر آن را با `-Keystore` بدهید و رمز را در اعلان امن وارد کنید. برای مدیریت راه دور، درگاه HTTPS ‌حلقهٔ محلی را با تونل SSH باز کنید و زنجیرهٔ گواهی را در کلاینت معتبر کنید. برای MCP، نشانی `baseUrl` را روی HTTPS تنظیم کنید و هنگام اجرای راه‌انداز کلاینت، `-Https` را اضافه کنید.
