# OlicraftCore 2.5.8 – Królewska Cytadela / Castle Spawn

Plugin source for Purpur/Paper 1.21.11, Java 21. Build with `mvn clean package`; GitHub Actions workflow is in `.github/workflows/build.yml`. The output is a shaded JAR with SQLite JDBC.

## OliCoin
- `/bal`, `/pay <nick> <amount>`, `/baltop` and `/top`.
- `/oc cheque <amount>` creates a paper cheque; `/oc coin <amount>` creates a physical gold-nugget token.
- Cheques and coins use unique persistent SQLite token IDs. A token can be redeemed only once, even if its item is copied.
- `/shop`, `/shop buy <MATERIAL> [amount]`, `/shop sell <MATERIAL> [amount]`; prices are configurable in `config.yml`.
- `/ah`, `/ah sell <price>`, `/ah buy <ID>`, `/ah cancel <ID>`; listings persist in SQLite, expire from public listings after the configured duration, and purchases debit/credit balances transactionally.

The shop and auction house currently use commands, not inventory GUIs. Expired auction listings are hidden; the seller can retrieve an expired listing with `/ah cancel <ID>`.

## Dungeons
- Tiers: F, E, B, A, S, S+.
- Two natural Nether entrance markers spawn every 10 minutes while at least one player is online; each remains for 60 minutes. Portal placement requires an open 10-block vertical column, keeps the full fixed dungeon footprint inside the world border and spaces active portals apart. Right-click the marker to start the matching tier; a failed start no longer consumes the portal.
- `/dungeon coordinats` lists active entrance coordinates. Admin test command: `/dungeon build <tier>`; playable admin command: `/dungeon run <tier>`.
- A run has two compact mob chambers and a final boss chamber. Clearing each mob chamber unlocks its reward chest and opens the iron-bar gate to the next stage. Mob spawn points are separated from the room chests, and the structure clearing bounds now cover the full entrance and boss-room footprint. Defeating the tier boss unlocks the two copper boss chests.
- Boss roster: F Husk (30 HP/3 damage), E Stray (45/4), B Cave Spider (60/5), A Vindicator (85/6), S Hoglin (110/7), S+ Ravager (140/8). S+ receives a more elaborate Netherite/gilded-blackstone visual treatment.
- Chest loot and OliCoin rewards scale by tier. Legendary weapon drops are integrated into the S/S+ boss chests. The S and S+ chances are configurable in `dungeons.special-weapons`.

## Other systems
Homes, TPA and RTP modules are included. Their runtime behavior still needs in-game testing.

## Build and test status
This archive is source code, not a ready-to-install JAR. Source archive integrity and basic project metadata can be checked here, but Maven compilation and live-server testing have not been performed in this environment. Build through GitHub Actions or `mvn clean package`, then test on a staging Purpur 1.21.11 server before replacing a live plugin. The S/S+ special-weapon drop logic is present in the source. It still requires live-server testing.


## Moduł broni żywiołów – początek

Dodano identyfikowane przez PDC przedmioty Inferno, Tidal, Windmace i Terra oraz komendę administratora `/weapon give <gracz> <inferno|tidal|windmace|terra>`. Broń może być nagrodą z bossów lochów S/S+: w S każda z dwóch skrzyń wykonuje osobny rzut, a w S+ jest jeden wspólny rzut na cały pokój bossa. Domyślne szanse 1% i 5% pozostają wartościami konfiguracyjnymi/prowizorycznymi.

Późniejsze wersje rozwinęły ten moduł o umiejętności PPM/LPM i integrację dropu z nagrodami bossów.

## Bronie żywiołów (2.0.0)

- **Inferno**: LPM – laser podpalający cel (Fire Aspect VII); PPM – ładowany Fireball (5 s, 12 obrażeń przed redukcją pancerza).
- **Tidal**: LPM – Riptide bez wymogu wody/deszczu i bez obrażeń; PPM – fala po 3 s, zadaje 6 obrażeń i odrzuca trafionych.
- **Windmace**: LPM – zwykły atak Mace z Wind Burst II i Density VII; PPM – mocny wyrzut gracza w górę.
- **Terra**: LPM – pułapka na 5 s, 1 serce obrażeń na sekundę; PPM – doskok i trzy kopce za graczem, które łapią przeciwników.

Uwaga techniczna: standardowe zdarzenia Bukkit/Paper nie przekazują momentu puszczenia PPM dla dowolnego przedmiotu. W tej wersji Fireball i fala uruchamiają się po pełnym czasie kanałowania, jeśli gracz nie zmieni slotu, nie dostanie obrażeń i nie przerwie akcji zmianą ręki/wyjściem. Dokładne anulowanie w chwili puszczenia PPM wymaga odczytu pakietów (np. ProtocolLib).


### Inferno – ładowanie Fireballa (2.1.0)
- Jedno kliknięcie PPM rozpoczyna 5-sekundowe ładowanie widoczne na pasku bossa.
- Gracz może obracać kamerą, ale każda zmiana pozycji, skok, odrzut, obrażenia lub zmiana przedmiotu przerywa ładowanie.
- Po pełnym naładowaniu Fireball wystrzeliwuje automatycznie. Nie jest wymagany żaden mod ani klient po stronie gracza.


## Inferno – ładowanie Fireballa (2.2.0)

- PPM rozpoczyna ładowanie przez 5 sekund (domyślnie).
- Pasek postępu jest widoczny jako BossBar; kamera może się obracać.
- Zmiana pozycji, otrzymanie obrażeń, zmiana slotu, wyrzucenie przedmiotu lub wyjście z serwera anuluje ładowanie.
- Po ukończeniu ładowania wystrzeliwany jest SmallFireball; obrażenia domyślnie 12 HP (6 serc) i podlegają redukcji pancerza.
- LPM emituje laser w zasięgu 12 bloków i podpala trafiony cel na 28 sekund (ustawienia odpowiadają efektowi Fire Aspect VII).
- Parametry można zmieniać w sekcji `weapons.inferno` w config.yml.
- Nie jest wymagany żaden mod ani klient po stronie gracza.

**Status:** źródła ZIP; kompilacja i test serwerowy nie zostały potwierdzone w tym środowisku.


## OlicraftCore 2.3.0 – Tidal
- PPM: ładowanie Water Wave przez 3 sekundy z niebieskim paskiem; ruch, obrażenia, zmiana slotu lub zmiana ręki przerywają ładowanie.
- Water Wave przesuwa się do przodu, zadaje konfigurowalne obrażenia (domyślnie 6 HP = 3 serca) i odrzuca trafione cele. Obrażenia podlegają redukcji pancerza. Fala zatrzymuje się na pełnym bloku.
- LPM: Riptide wyrzuca gracza w kierunku patrzenia, działa bez wody i deszczu, nie zadaje obrażeń. Obsługuje także zamach przy ataku w encję.
- Parametry Tidal znajdują się w sekcji `weapons.tidal` w config.yml.


## OlicraftCore 2.5.0 – Terra i drop broni specjalnych

### Terra 🌍
- LPM: Earth Trap – unieruchamia cel na 5 sekund i zadaje 2 HP (1 serce) co sekundę; obrażenia typu MAGIC omijają zwykłą redukcję pancerza.
- PPM: Earth Dash – szarża do przodu i dokładnie trzy kopce deepslate za graczem; trafione istoty zostają złapane przez Earth Trap.
- Cooldowny i parametry umiejętności są konfigurowalne w `weapons.terra`.

### Drop broni w lochach
- Loch S: każda z dwóch skrzyń bossa wykonuje niezależny rzut 1%; maksymalnie jedna broń w każdej skrzyni.
- Loch S+: jeden wspólny rzut 5% dla obu skrzyń; maksymalnie jedna broń w całym pokoju bossa.
- Wylosowana broń jest jedną z czterech: Inferno, Tidal, Windmace lub Terra.
- Poziomy F, E, B i A nie losują broni specjalnych.
- Szanse można zmieniać w `dungeons.special-weapons`.

Weryfikacja wydania: archiwum ZIP i składnia YAML sprawdzone. To paczka źródeł; kompilacja Maven i test na serwerze Purpur nie zostały wykonane w tym środowisku.


## OlicraftCore 2.5.1 – poprawka obsługi LPM

- Poprawiono aktywację LPM dla Inferno, Tidal i Terra podczas zamachu w encję. Sam `PlayerInteractEvent` nie obejmuje niezawodnie ataku w moba/gracza, dlatego umiejętności obsługuje teraz także `PlayerAnimationEvent`.
- Cooldowny zapobiegają podwójnemu uruchomieniu, jeśli serwer wyśle oba zdarzenia.
- Windmace nadal używa zwykłego ataku maczugą; nie uruchamia dodatkowej umiejętności LPM.

## Weryfikacja 2.5.1

- ZIP: kontrola integralności.
- `config.yml` i `plugin.yml`: parsowanie YAML oraz kontrola wymaganych ustawień.
- Kod: kontrola obecności handlera animacji LPM i reguł dropu S/S+.
- Maven/Paper API oraz działanie na żywym Purpurze: niezweryfikowane w tym środowisku (brak Maven i serwera testowego). Paczka zawiera źródła, nie gotowy JAR.


## Zwój Lochów
- Administrator wydaje zwój: `/scroll give <gracz> <ilość>`.
- Gracz klika PPM trzymając zwój, aby otworzyć menu aktywnych portali.
- W menu wybiera konkretny portal (poziom i koordynaty).
- Po udanym teleportowaniu trafia na bezpieczne miejsce przed portalem, twarzą do wejścia. Musi sam wejść w portal, aby rozpocząć wybrany loch.
- Zwój zużywa się dopiero po udanym teleportowaniu; brak aktywnych portali, wygasły portal lub niebezpieczne miejsce nie zużywają zwoju.


## Królewska Cytadela Olicraft (2.5.8)
- `/setspawn` nadal zapisuje wyłącznie zwykły punkt spawnu i nie buduje konstrukcji.
- `/setcastlespawn` wkleja model `castle.schem` względem zapisanego punktu spawnu. Wymaga `olicraft.admin`; można wywołać z konsoli.
- Model ma wymiary 81 × 44 × 81 bloków. Zawiera cztery wieże żywiołów, mury i bramę, główną salę, dziedziniec, kryształową fontannę, magiczne drzewo, pawilon portali i działającą skrzynię Endu.
- Wklejanie odbywa się w partiach po 2500 bloków na tick. Ochrona aktywuje się po zakończeniu wklejania.
- Ochrona obejmuje budowanie/niszczenie przez zwykłych graczy, PvP (także pociski), ataki potworów, naturalny spawn wrogich mobów, eksplozje, griefing mobów i rozprzestrzenianie ognia. Administratorzy z `olicraft.admin` mogą budować. Interakcje z blokami, w tym Ender Chest, pozostają dostępne.
- Model nie jest automatycznie wklejany po restarcie; ustawienia zwykłego `/setspawn` pozostają niezależne.

## Weryfikacja 2.5.8
- YAML `plugin.yml` i struktura NBT/GZIP schematu sprawdzone.
- ZIP źródłowy przechodzi test integralności.
- Maven nie jest dostępny w tym środowisku, dlatego kompilacja JAR i test na serwerze Purpur 1.21.11 nie zostały potwierdzone.

## System rang (2.5.10)
- KIT GRACZ: `/kit gracz`, cooldown 10 minut; pełna skórzana zbroja, kamienny miecz/kilof/siekiera, 16 chleba i 16 pochodni.
- Kity VIP/SVIP/CRAFT: `/kit vip|svip|craft`, cooldown 24 godziny; tylko kit własnej najwyższej aktywnej rangi oraz KIT GRACZ.
- Vouchery rang są zaklętymi książkami z identyfikatorem PDC i aktywuje się je PPM. Standardowy czas vouchera należy ustawić w komendzie `/rank givevoucher <gracz> <VIP|SVIP|CRAFT> <dni>`; VIP z Daily Rewards może być wydany na 3 dni.
- Admin: `/rank set <gracz> <VIP|SVIP|CRAFT> <dni>`, `/rank remove <gracz>`, `/rank check <gracz>`, `/rank givevoucher <gracz> <VIP|SVIP|CRAFT> <dni>`.
- VIP: `/ec`, `/repair all`, `/wb`, +3 home, 2 aukcje.
- SVIP: VIP + `/anvil`, `/stonecutter`, +6 home, 5 aukcji.
- CRAFT: SVIP + `/smithingtable`, `/grindstone`, +10 home, 10 aukcji.
- Rangi i cooldowny kitów są przechowywane w SQLite (`olicraft.db`).


## Daily Rewards (2.5.10)
- `/daily` opens the 20-day calendar rewards GUI.
- One claim per calendar day; missing a full day resets the streak to day 1.
- Day 7 defaults to a 3-day VIP voucher; day 20 is a configurable grand reward.
- Configure entries under `daily-rewards.days.<1..20>` using `ITEM:MATERIAL:amount` or `VOUCHER:RANK:days`.
- Dungeon rank vouchers: tier A can roll VIP, tier S SVIP, and tier S+ CRAFT vouchers. Odds and duration are configurable under `dungeons.rank-vouchers`. Current odds are provisional defaults.

## OlicraftCore 2.5.11 – Chest system

- Added five physical crate tiers: Pospolita (CHEST), Niepospolita (TRAPPED_CHEST), Rzadka (BARREL), Epicka (COPPER_CHEST), and CRAFT (ENDER_CHEST).
- Admin setup: look at the matching block and use `/chest set <pospolita|niepospolita|rzadka|epicka|craft>`.
- Admin key issue: `/chest givekey <gracz> <typ> [ilość]`.
- Crate keys are Tripwire Hooks secured with a plugin PersistentDataContainer value; renamed/faked hooks do not work.
- Right-clicking a registered crate consumes exactly one matching key and grants exactly one random configured reward.
- Opening is blocked without the matching key or without at least one free main-inventory slot. A blocked opening does not consume a key.
- Loot pools are configurable under `chests.loot` and support ITEM, MONEY (backed OliCoin cheque), VOUCHER, KEY and WEAPON (one of the four elemental special weapons) rewards.
- Dungeon chests now have an independent chance to contain a crate key. Configured room/boss chances: F 15/30%, E 20/40%, B 25/50%, A 30/60%, S 35/70%, S+ 40/80%. Eligible keys follow the agreed tier mapping (F: common; E: common/uncommon; B: uncommon/rare; A: rare/epic; S and S+: epic/CRAFT).

Build and live-server testing are still required; this source package has not been compiled against Paper/Purpur in this environment.


## OlicraftCore 2.5.13 – Dungeon safety and reliability fixes

- Generated dungeon footprints are reserved persistently in the plugin config to prevent later dungeon builds from overlapping completed instances.
- Natural portal placement checks the complete build volume and rejects player-built/non-natural blocks, protecting nearby builds from the generator's clearing pass.
- Reserved dungeon areas are protected from player block breaking/placing, explosions, fire spread/burning, and entity block-changing (for example, Ravager/Enderman block interactions), including after a server restart.
- Boss projectile damage now uses the configured tier damage for ranged bosses as well as melee hits.
- Starting a run validates the player, tier, configured Nether world and requested origin; failed teleports abort the run instead of leaving an active orphaned instance.
- Admin `/dungeon build` now checks the entire build volume and world border, reserves the footprint persistently, and releases the reservation if generation fails. This prevents accidental overwriting of player builds and later overlap with generated dungeons.

Build/test status: source-level changes only. YAML parsing and ZIP integrity checks passed; Java parsing reported no syntax diagnostics, but dependency resolution, Maven compilation and live Paper/Purpur tests are still required.
