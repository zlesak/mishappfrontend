# Nasazení MISH APP

Aplikace je jeden kontejner (`app`) doplněný o databázi, Keycloak a bránu. Celý stack se spouští
z adresáře [`infra/`](../infra/README.md).

---

## 1. Dá se nasazovat rovnou z GitHubu?

Ano, a repozitář je na to už připravený ve dvou úrovních.

### a) Sestavení image v GitHub Actions

Workflow [`docker-image.yml`](../.github/workflows/docker-image.yml) sestaví image a publikuje jej do
GitHub Container Registry (`ghcr.io/zlesak/mishappfrontend`). `Dockerfile` je vícefázový, takže build
nepotřebuje nic předpřipraveného — stačí `docker build .`.

Server pak nasazuje **hotový image**, nikoli zdrojový kód:

```bash
docker compose -f infra/docker-compose.yml pull app && docker compose -f infra/docker-compose.yml up -d
docker compose -f infra/docker-compose.yml restart gateway
```

Aby `app` používal image z registru místo lokálního buildu, přidejte na server soubor
`infra/docker-compose.override.yml`:

```yaml
services:
  app:
    image: ghcr.io/zlesak/mishappfrontend:latest
    build: !reset null
```

### b) Automatické nasazení po pushi

Tady jsou tři reálné možnosti, seřazené podle toho, jak dobře se hodí pro server doma nebo ve škole:

| Způsob | Jak funguje | Kdy dává smysl |
|---|---|---|
| **Pull na straně serveru** (doporučeno) | Na serveru běží [Watchtower](https://containrrr.dev/watchtower/) nebo cron, který jednou za čas zkusí `docker compose pull && up -d` | Server je za NATem nebo doma — nepotřebuje veřejnou IP ani otevřený port |
| **SSH deploy z Actions** | Workflow se přes SSH připojí na server a spustí `pull && up -d` | Server má veřejnou adresu a můžete do GitHubu uložit SSH klíč |
| **Self-hosted runner** | Na serveru běží GitHub Actions runner, který nasazení provede lokálně | Chcete v Actions vidět i log nasazení a nevadí vám runner navíc |

Ať nasazení spouští cokoli, po výměně kontejneru aplikace musí následovat `docker compose restart gateway`,
jinak brána vrací 502. Watchtower to sám neudělá.

Pro Raspberry Pi doma je jednoznačně nejjednodušší **první varianta**: nic se nemusí zvenku
otevírat.

> Pozor na architekturu: Raspberry Pi je ARM64. Buď image sestavujte multiplatformně
> (`docker/build-push-action` s `platforms: linux/amd64,linux/arm64`), nebo nechte Pi sestavit image
> lokálně přes `docker compose up -d --build`. První build na Pi trvá desítky minut.

---

## 2. Dají se na GitHubu ukládat produkční tajné klíče?

**Ano — v GitHub Actions Secrets, ale s omezeními, která je potřeba znát.**

Co GitHub nabízí:

- **Repository secrets** – šifrované, dostupné jen běžícím workflow. V logu se automaticky maskují.
- **Environment secrets** – navíc s možností vyžádat schválení před nasazením (`production`
  environment s required reviewers). Pro obhajobu je to hezky doložitelné.
- **Organization secrets** – sdílené napříč repozitáři.

Co GitHub **negarantuje** a co je proto potřeba dodržet:

1. **Kdokoli s právem pushnout workflow si secret může vypsat.** Na veřejném repozitáři proto nikdy
   nespouštějte workflow se secrety nad pull requesty z forků (`pull_request_target` je past).
2. **Secrety nepatří do souborů v repozitáři.** Proto je `infra/.env` v `.gitignore` a v repozitáři
   jsou jen šablony [`.env.example`](../infra/.env.example) (vývoj) a
   [`.env.production.example`](../infra/.env.production.example) (produkce, bez jediné použitelné
   hodnoty).
3. **Secret nejde přečíst zpět** — jde jen přepsat. Uložte si je i do správce hesel.
4. **Rotace**: po obhajobě nebo odchodu spolupracovníka klíče vyměňte. Aplikace je na to připravená,
   všechny hodnoty jsou v jednom `.env`.

Pro tento projekt doporučuji jednoduchý model: **secrety pro produkci žijí v `.env` na serveru**
(vlastník `600`), GitHub Secrets obsahují jen přístup potřebný pro CI (token do registru, případně
SSH klíč pro deploy). Aplikační hesla tak nikdy neopustí server.

Vygenerování hodnot:

```bash
openssl rand -base64 32
```

---

## 3. Dá se nasazení simulovat na Raspberry Pi?

**Ano, a je to dobrý způsob, jak ověřit produkční nasazení nanečisto.** Celý stack je běžný
`docker compose`, žádná služba nevyžaduje x86.

### Co budete potřebovat

- Raspberry Pi 4 nebo 5, ideálně **8 GB RAM** (4 GB stačí, ale Keycloak + Mongo + JVM jsou těsné)
- **64bitový** systém (Raspberry Pi OS 64-bit nebo Ubuntu Server) — 32bit nestačí, MongoDB 7 na něm
  neběží
- SSD nebo kvalitní SD kartu; MongoDB a GridFS zapisují modely v řádu stovek MB
- Docker a Docker Compose

### Postup

```bash
sudo apt update && sudo apt install -y docker.io docker-compose-plugin
sudo usermod -aG docker $USER   # a odhlásit/přihlásit
```

```bash
git clone https://github.com/zlesak/mishappfrontend && cd mishappfrontend/infra
cp .env.production.example .env && chmod 600 .env   # a vyplnit hodnoty
docker compose up -d --build
```

Aby se správce dostal do administrace Keycloaku, spusťte ještě jednou `sh keycloak/admin-console.sh`, až Keycloak
naběhne (`docker compose ps` u něj ukáže `healthy`). Proč a jak se do ní chodí, je v části
[Administrace Keycloaku](#administrace-keycloaku-přes-ssh-tunel).

Do `.env` nastavte `EXTERNAL_BASE_URL` na adresu, pod kterou budete Pi otevírat — buď hostname
v lokální síti (`https://mish.local`), nebo veřejnou doménu. Pokud `HTTPS_PORT` není 443, patří do
adresy i port (`https://mish.local:8443`).

Platí jen tvar `https://jméno` nebo `https://jméno:port`, bez cesty a bez lomítka na konci; místo jména
může být IP adresa (IPv6 v hranatých závorkách). Jméno s diakritikou zapište v ASCII podobě (`xn--…`). S jinou hodnotou vede přesměrování na `misconfigured.invalid`.

Brána odpoví i pod jiným jménem nebo IP adresou, ale přesměrovává vždy jen na `EXTERNAL_BASE_URL`, i z HTTP
na HTTPS.

Při změně adresy ji povolte i v Keycloaku u klienta aplikace (*Valid redirect URIs*, *Valid post logout redirect URIs*),
jinak přihlášení skončí chybou `Invalid parameter: redirect_uri`.

### Změna nastavení a nová verze

Po změně `.env` spusťte `docker compose up -d` a potom `docker compose restart gateway`. Po stažení nové verze (`git pull`) spusťte

```bash
docker compose up -d --build
docker compose restart gateway
```

S hotovým image použijte místo prvního řádku `docker compose pull app && docker compose up -d`.

Potřeba jsou oba kroky. Samotný `restart` nechá starý kontejner s původním nastavením a brána pak nemusí
naběhnout. Samotné `up` nepozná změněný `nginx.conf` a po výměně kontejneru aplikace by brána vracela 502.

Po změně `KEYCLOAK_ADMIN_PORT` a po přechodu z verze, která skript `infra/keycloak/admin-console.sh` ještě neměla, spusťte
i ten, viz [Administrace Keycloaku](#administrace-keycloaku-přes-ssh-tunel). Jinak se do ní nepřihlásíte; aplikace samotná poběží.

### Na co si dát pozor

| Věc | Poznámka |
|---|---|
| **Paměť** | JVM si vezme, co může. Přidejte `JAVA_TOOL_OPTIONS: "-XX:MaxRAMPercentage=50"` do prostředí služby `app`. |
| **Uživatel v kontejneru** | Aplikace běží jako `mish` (uid 1001), ne jako root. Pokud do kontejneru přimountujete adresář z hostitele, musí být pro toto uid zapisovatelný. |
| **První build** | Sestavení Vaadin frontendu na Pi trvá 20–40 minut. Rychlejší je sestavit image v Actions pro `linux/arm64` a jen jej stáhnout. |
| **Certifikát** | `cert-init` vyrobí self-signed certifikát, u kterého bude prohlížeč varovat. Pro reálný provoz použijte Let's Encrypt (viz níže). |
| **Porty** | Pokud Pi visí na veřejné IP, propusťte jen 80 a 443. Mongo se ven nepublikuje a administrace Keycloaku je jen na serveru samotném, viz [Administrace Keycloaku](#administrace-keycloaku-přes-ssh-tunel). |
| **Verze Dockeru** | Použijte 28 nebo novější (`docker version`, část *Server*). Starší pouští na porty určené jen pro server i počítače ve stejné místní síti, tedy i k administraci Keycloaku. Balík `docker.io` z distribuce může být starší; pak nainstalujte Docker podle [jeho návodu](https://docs.docker.com/engine/install/). |
| **Zálohy** | Vše podstatné je ve volume `mongo-data`. Zálohujte jej (`docker run --rm -v mish_mongo-data:/data -v $PWD:/backup alpine tar czf /backup/mongo.tgz /data`). |
| **Obnova samotné aplikace** | `docker compose up -d --force-recreate app` nechá stack na 502. Nový kontejner dostane jinou adresu v síti, ale nginx si tu původní drží z doby, kdy startoval, a sám ji nepřeloží znovu. Restartujte proto i bránu: `docker compose restart gateway`. |

### Skutečný certifikát

Nejjednodušší varianta bez zásahu do compose: vygenerujte certifikát pomocí `certbot` na hostiteli
a nakopírujte jej do volume brány:

```bash
docker run --rm -v mish_gateway-certs:/certs -v /etc/letsencrypt/live/DOMENA:/le:ro alpine sh -c "cp /le/fullchain.pem /certs/ && cp /le/privkey.pem /certs/"
```

Potom `docker compose restart gateway`. `cert-init` vlastní certifikát nepřepíše — generuje jen
tehdy, když žádný neexistuje.

---

## Kontrolní seznam před ostrým během

- [ ] `.env` vychází z `.env.production.example` a nemá jedinou prázdnou hodnotu
- [ ] `EXTERNAL_BASE_URL` je přesně adresa, kterou uživatelé otevírají, včetně `https://` a případného portu, bez lomítka na konci.
      Brána na jinou adresu nepřesměruje
- [ ] `KEYCLOAK_COMMAND` začíná na `start`, nikoli `start-dev` — dev režim vypíná kontroly, které
      produkce potřebuje, a Keycloak jej pro ostrý provoz nepodporuje
- [ ] `KEYCLOAK_COMMAND` neobsahuje `--import-realm`, jinak by se do čerstvého Keycloaku naimportovali
      demo uživatelé `alice` a `bart` se známými hesly (odstranit `infra/keycloak/realms/*.json`
      z nasazení nic nestojí a je to druhá pojistka)
- [ ] Administrace Keycloaku se otevře přes [SSH tunel](#administrace-keycloaku-přes-ssh-tunel) a na veřejné
      adrese (`https://…/auth/admin/`) brána odpoví 404
- [ ] Docker na serveru je verze 28 nebo novější
- [ ] V Keycloaku vytvořen vlastní realm (ne `master`, ten brána nepustí) a *confidential* klient, jeho secret
      vyplněn v `.env`
- [ ] Role se dostanou do ID tokenu: nový realm je posílá jen v access tokenu, který aplikace nečte,
      takže by učitel po přihlášení neměl žádná práva. **Client scopes → roles → Mappers → realm roles**,
      zapnout **Add to ID token** (`roles` nemusí být na první stránce seznamu, vyhledejte ho)
- [ ] Uživatelé v produkčním realmu mají vyplněný e-mail, jméno i příjmení. Komu něco chybí, toho
      Keycloak při přihlášení nejdřív zastaví na formuláři „Update Account Information“
- [ ] V realmu `master` založen trvalý správce a dočasný účet z `KEYCLOAK_ADMIN_USER` smazán — Keycloak
      na něj upozorňuje pruhem nahoře v administraci
- [ ] Účet správce v realmu `master` je chráněný: zapnutá ochrana proti hádání hesel a druhý faktor, viz
      [Ochrana účtu správce](#ochrana-účtu-správce)
- [ ] V produkčním realmu zapnutá ochrana proti hádání hesel — nový realm ji má **vypnutou**. Hodnoty
      a místo v administraci jsou v části [Ochrana přihlašování](#ochrana-přihlašování-proti-hádání-hesel)
- [ ] Brána má důvěryhodný certifikát
- [ ] Nastavené zálohování volume `mongo-data`
- [ ] Ověřeno přihlášení, vytvoření kapitoly, nahrání modelu a průchod kvízem

---

## Administrace Keycloaku přes SSH tunel

Brána pouští z Keycloaku ven jen realm aplikace (`KEYCLOAK_REALM`) a soubory jeho přihlašovacích stránek.
Administrace a realm `master` na veřejné adrese nejsou, brána na ně odpoví 404. Jsou jen na portu
`KEYCLOAK_ADMIN_PORT` (výchozí 8180), který je otevřený pouze uvnitř serveru. Z vlastního počítače se k němu dostanete
přes SSH, tedy stejným přihlášením, jakým server spravujete.

**Jednou, na serveru.** Po prvním spuštění stacku, a u starší instalace po přechodu na verzi s touto kapitolou,
spusťte v adresáři `infra`:

```bash
sh keycloak/admin-console.sh
```

Skript nastaví, aby i přihlášení správce běželo na této adrese. Použije účet z `.env` (`KEYCLOAK_ADMIN_USER`). Pokud
už jste ho smazali nebo mu změnili heslo, připište jméno správce a skript se na heslo zeptá:
`sh keycloak/admin-console.sh jmeno`. Účtem s druhým faktorem se skript přihlásit neumí; založte si pro něj
[dočasného správce](#když-se-správce-nemůže-přihlásit) a po přihlášení ho zase smažte.

**Pokaždé, na svém počítači:**

1. Otevřete terminál (ve Windows PowerShell) a spusťte příkaz níže. Místo `uzivatel` a `mish.example.org` dosaďte jméno
   a adresu, kterými se na server přihlašujete přes SSH.

   ```bash
   ssh -N -L 8180:127.0.0.1:8180 uzivatel@mish.example.org
   ```

   Po přihlášení se nic nevypíše a příkaz neskončí. To je v pořádku, okno nechte otevřené.
2. V Chromu, Edgi nebo Firefoxu otevřete <http://localhost:8180/auth/admin/> a přihlaste se účtem správce Keycloaku.
   Adresu pište s `localhost`. `http` tu nevadí, data mezi počítačem a serverem šifruje SSH.
3. Až skončíte, odhlaste se a v okně s příkazem stiskněte `Ctrl+C`. Tím se cesta zavře.

| Co se děje | Proč a co s tím |
|---|---|
| `bind: Address already in use` | Port 8180 na vašem počítači používá jiný program. Zavřete ho, nebo změňte port (níže). Číslo musí být na obou stranách příkazu stejné jako v `KEYCLOAK_ADMIN_PORT`: na jiné adrese Keycloak administraci neotevře a odpoví 404. |
| `docker compose up` hlásí, že port 8180 je obsazený (`port is already allocated`, `address already in use`) | Používá ho jiný program na serveru a Keycloak kvůli tomu nenaběhne. V `.env` nastavte jiný `KEYCLOAK_ADMIN_PORT` a spusťte příkaz znovu. |
| Stránka se nenačte vůbec | Neběží příkaz `ssh`, nebo na serveru neběží Keycloak (`docker compose ps`). |
| `channel … open failed` v okně s `ssh` | Keycloak na serveru neběží nebo má jiný `KEYCLOAK_ADMIN_PORT`, případně SSH server tunely zakazuje (`AllowTcpForwarding`). |
| Asi po deseti vteřinách „Something went wrong“ a „Timeout when waiting for 3rd party check iframe message.“ | Na serveru neproběhl `sh keycloak/admin-console.sh`, nebo ne znovu po změně portu. |
| Po přihlášení se znovu objeví přihlašovací stránka nebo chyba o cookies | Prohlížeč na adrese `http://localhost` neukládá zabezpečené cookies (může se stát v Safari). Použijte jiný. |

**Změna portu.** V `.env` nastavte `KEYCLOAK_ADMIN_PORT` (jen číslo) a spusťte `docker compose up -d`,
`docker compose restart gateway` a znovu `sh keycloak/admin-console.sh`. V příkazu `ssh` i v prohlížeči pak použijte nové číslo.
Skript se neumí přihlásit účtem s druhým faktorem. Máte-li ho zapnutý, udělejte místo skriptu ještě **před** změnou `.env`
v administraci tohle: realm `master` → **Realm settings → General → Frontend URL**, přepsat číslo portu a uložit.
Konzole pak přestane fungovat, dokud změnu nedokončíte v `.env`.

### Ochrana účtu správce

Správce Keycloaku může změnit kterýkoli účet i roli. V administraci vyberte přes **Manage realms** realm `master` (vlevo nahoře je pak napsáno „Keycloak“):

- **Hádání hesel:** v **Realm settings → Security defenses → Brute force detection** nastavte stejné hodnoty jako
  v [následující části](#ochrana-přihlašování-proti-hádání-hesel). Nový `master` má ochranu **vypnutou**.
- **Druhý faktor:** v **Users** klepněte na správce, do **Required user actions** přidejte **Configure OTP** a uložte. Při
  dalším přihlášení Keycloak ukáže QR kód pro aplikaci v telefonu (např. FreeOTP nebo Google Authenticator) a od té doby
  chce kromě hesla i kód z ní. Totéž udělejte u každého dalšího správce.

Založte si i druhého správce s vlastním telefonem nebo si při nastavení uložte tajný klíč (odkaz **Unable to scan?**) do správce hesel.

### Když se správce nemůže přihlásit

Po ztrátě telefonu nebo hesla založte na serveru dočasného správce. Od prvního příkazu, než Keycloak znovu naběhne, se
nikdo nepřihlásí ani do aplikace; data zůstanou. Příkazy zadávejte v adresáři `infra` **po jednom**, druhý se ptá na heslo nového účtu:

```bash
docker compose stop keycloak
docker compose run --rm keycloak bootstrap-admin user --username obnova
docker compose start keycloak
docker compose restart gateway
```

Přes tunel se pak přihlaste jako `obnova`. V realmu `master` otevřete **Users** → svůj účet → **Credentials** a u **Otp** zvolte
v nabídce se třemi tečkami **Delete**, případně nastavte nové heslo přes **Reset password**. Přihlaste se svým účtem, účet
`obnova` hned smažte (**Users** → tři tečky u jména → **Delete**) a druhý faktor si nastavte znovu.

---

## Ochrana přihlašování proti hádání hesel

Přihlašovací stránka je dostupná komukoli z internetu. V [administraci Keycloaku](#administrace-keycloaku-přes-ssh-tunel) vyberte vlevo nahoře přes **Manage realms**
produkční realm a otevřete **Realm settings → Security defenses → Brute force detection**. Nastavte
a uložte:

| Pole | Hodnota | Význam |
|---|---|---|
| **Brute Force Mode** | **Lockout temporarily** | Výchozí **Disabled** pokusy nijak nebrzdí. Obě volby s „permanently“ by komukoli, kdo zná uživatelské jméno, dovolily vyřadit studentovi účet do zásahu správce. |
| **Max login failures** | 5 | Po kolika chybných heslech se účet zamkne. |
| **Maximum Secondary Authentication Failures** | 0 | Ponechat výchozí; týká se druhého faktoru, který aplikace nepoužívá. |
| **Strategy to increase wait time** | Multiple | Ponechat výchozí; zámek roste po násobcích pěti chyb. |
| **Wait increment** | 1 minuta | Délka prvního zámku; s každými dalšími pěti chybami o minutu roste. |
| **Max wait** | 15 minut | Delší zámek nenastane. |
| **Failure reset time** | 12 hodin | Po této době bez další chyby se počítadlo vynuluje. |
| **Quick login check milliseconds** | 1000 | Dvě chyby rychleji po sobě zamknou účet hned, bez čekání na pátou. |
| **Minimum quick login wait** | 1 minuta | Délka zámku po takto rychlých chybách. |

Stejné hodnoty má vývojový `mock-realm`. I dočasný zámek může cizí člověk opakovaně vyvolávat, student
se ale po jeho vypršení dostane dovnitř bez správce.

### Co se děje při zamčení

- Uživatel vidí **stejnou hlášku jako při chybném hesle** („Invalid username or password.“), a to i když
  zadá heslo správně. Že je účet zamčený, se nedozví. Až tedy někdo nahlásí, že mu „nejde správné
  heslo“, zkontrolujte nejdřív zámek.
- První zámek trvá minutu a skončí sám. Pokusy během zámku se nepočítají a neprodlužují ho. První chyba
  po jeho vypršení ale účet zamkne znovu; úspěšné přihlášení počítadlo vynuluje.
- Zámek platí pro účet, ne pro adresu: ostatní uživatelé se přihlašují dál.

### Jak účet odemknout

Obvykle stačí minutu počkat (po opakovaných chybách až 15 minut). Hned to jde v administraci Keycloaku ve správném realmu:

- **Jeden účet:** **Users** (zamčený má u jména štítek „Temporarily locked“) → klepnout na jméno →
  vypnout přepínač **Temporarily locked**. Platí okamžitě, bez **Save**.
- **Všechny účty:** **Users** → nabídka se třemi tečkami vedle **Add user** → **Unlock all users** →
  potvrdit **Unlock**.

> **Save** v detailu zamčeného účtu zámek také zruší, i když jste chtěli změnit jen něco jiného. Hláška
> „Account is disabled, contact your administrator.“ se zámkem nesouvisí: účet někdo zakázal a povolí se
> přepínačem **Enabled** vpravo nahoře.
