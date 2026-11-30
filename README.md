# MillToDo

Feladatkezelő a Mill appcsaládban, a Todoist mintájára. Egyetlen `index.html`, a felület a MillNotes-éval azonos, csak a színek a MillToDo logójáéi (smaragd → cián).

## Mit tud

- **Gyűjtő**: ide kerül minden gyors felírás (+ gomb, widget, csempe, hang, megosztás). Jobbra húzva feladat lesz belőle, balra húzva a MillNotes **Gyorsjegyzetek** mappájába kerül, a felírás napjának jegyzetébe.
- **Ma**: reggeli átválogatás a lejártakra, napi sorrend számozással (1, 2, 3…), fókusz-keret („Ha marad idő”), terhelésjelző, lista vagy napszakos idővonal a naptáreseményekkel, „Mi a következő?”, kocka, napzárás.
- **Következő**: 3 hét előre, napokra bontva, eseményekkel; asztalon a feladat napra húzható.
- **Projektek** korlátlan mélységben, szakaszokkal; a legfelső szint a terület. Címkék, saját szűrők, Várakozás, Elvégzett (napló, sorozat), heti áttekintés.
- **Gyorsfelvétel magyarul**: `Áfás számla holnap 9 #Menza p1 ~5`, `minden hétfő 6 nagybani`, `dec 5`, `3 nap múlva`, `@telefon`, `makacs`.
- **Emlékeztetők**: Androidon natív értesítés, a makacs (P1) feladatoké nem söpörhető le, és 10 percenként újra jelez. Reggeli összefoglaló, napzárás, heti áttekintés, Gyűjtő-ürítő.
- **Kerülgetett feladat**: 3 halasztás után rákérdez, mi legyen vele.
- **Képek** a feladatokhoz (és a MillNotes jegyzetekhez).
- **MillNotes**: a jegyzetben a `!!`-lel kezdődő sor feladat lesz, a kipipálás mindkét helyen látszik.
- **Google Naptár**: oda-vissza a fő naptárral, az `apps-script/Code.gs` hídon át (beállítás: Beállítások → Google Naptár).
- **Todoist áthozatal** API-tokennel.

## Felépítés

- `index.html` – az egész app (GitHub Pages-en is fut).
- `android/` – WebView-csomagolás natív értesítéssel, ToDo és Naptár widgettel, gyorsbeállítás-csempével, megosztással, diktálással és háttérszinkronnal. A GitHub Actions építi, az `apk-latest` kiadásból tölthető le.
- `windows/` – WebView2-csomagolás; a `win-latest` kiadásból tölthető le, az `install-startmenu.ps1` teszi a Start menübe.
- `apps-script/Code.gs` – a Google Naptár híd.

Adat: ugyanaz a Firebase-projekt és fiók, mint a MillNotes-é, a `users/<uid>/todo` ágon.
