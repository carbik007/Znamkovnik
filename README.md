# Známkovník 1.0.6

Android 9+ · Jan Carbol / OpenAI

Digitalizace filatelistických alb. Fotografování celé stránky, import obrázku, návrh výřezů, ruční kreslení a úprava obdélníků, galerie a katalog, počet kusů, údaje, filtrování, CSV. Originální soubor a normalizovaný náhled zůstávají v privátním úložišti aplikace.

Automatická detekce bez AI je heuristika pro světlé známky na tmavém pozadí. Překryvy, světlé stránky a reflexe mohou vyžadovat ruční úpravu. Volitelná AI (OpenAI, vlastní API klíč s kreditem) navrhne výřezy a popisy; fotografie se odesílá jen po potvrzení, klíč se ukládá šifrovaně v privátním úložišti aplikace pomocí Android Keystore a lze jej otestovat nebo odstranit v Nastavení. Nejde o garantovanou katalogovou identifikaci. Zcela skrytou známku nelze z fotografie poznat. CSV neobsahuje obrázky a není úplnou zálohou.

## Sestavení a aktualizace

GitHub Actions sestaví debug APK po každém push do main (v Actions > poslední běh > Artifacts). Debug APK je pouze pro testy; jeho podpis se mezi běhy může měnit. Pro dlouhodobé použití a zachování dat nainstalujte až podepsané APK z Releases.

Pro stabilní podepsané vydání vytvořte jeden privátní podpisový klíč (nikdy jej necommitujte):
```sh
keytool -genkeypair -v -keystore znamkovnik.jks -storetype PKCS12 -alias znamkovnik -keyalg RSA -keysize 3072 -validity 10000
base64 -w0 znamkovnik.jks
```
V GitHub Settings → Secrets and variables → Actions vložte dva Repository secrets:
- ANDROID_KEYSTORE_BASE64: Base64 obsahu keystore
- ANDROID_KEYSTORE_PASSWORD: heslo klíče a úložiště (stejné)

Zálohujte soubor a heslo bezpečně mimo GitHub. Po zvýšení versionCode, versionName v app/build.gradle i VERSION v MainActivity a push do main GitHub Actions automaticky vytvoří nový tag a publikuje podepsané Znamkovnik.apk do Releases. Workflow kontroluje, že čísla verzí souhlasí a certifikát APK má shodný otisk s trvalým klíčem. Již vydanou verzi znovu nevydává. Podpisový klíč nesmí být nahrazen jiným. Aplikace sama kontroluje veřejné Releases při spuštění; po potvrzení stáhne a ověří balíček, podpis a vyšší versionCode a otevře systémový instalátor. Android vyžaduje potvrzení instalace a případně povolení instalace z tohoto zdroje.

Lokálně: Android SDK 35, Gradle 8.9, JDK 17. `gradle :app:assembleDebug`.

Verze 1.0.2 opravuje potvrzovací dialogy WebView a zobrazuje stav rozpoznávání, dobu průběhu i chyby u tlačítka AI.

Verze 1.0.3 používá originální fotografii a druhý snímek s očíslovanou mřížkou, validuje formát bbox a nabízí GPT-6.2 Sol a GPT-6 Luna. Model nemusí přesně lokalizovat známky, výřezy zkontrolujte.

Verze 1.0.4: analýza samostatného výřezu v detailu, odhad roku vydání a orientační rozpětí ceny za kus v CZK. Odhad je bez živých tržních dat, lze jej upravit. Export CSV obsahuje nové cenové údaje.


Verze 1.0.5: výběr fotografie přímo z galerie nebo ze souborů, otočení stránky o 90° v obou směrech se zachováním výřezů, zvětšení jednotlivých známek gestem dvou prstů nebo tlačítky.

Verze 1.0.6: po každém AI požadavku (stránka, detail, test) zobrazuje okno odhad ceny z vrácené spotřeby API, v USD a orientačně v Kč. Standardní sazby dle https://developers.openai.com/api/docs/pricing k 26. 12. 2026; kurz USD/CZK je ručně upravitelný. Při chybějící spotřebě nebo neznámém modelu se cena neodhaduje. Nejde o konečné vyúčtování.
