# Little Android Brother

Tableau de bord Android TV / tablette (paysage) du Liège Hackerspace : caméras UniFi,
météo, musique moOde, prochains départs TEC et SNCB. Tourne comme écran d'accueil d'une box.

## Build

Prérequis : JDK 17 et SDK Android (plateforme 36), chemin du SDK dans `local.properties`
(`sdk.dir=…`).

```bash
./gradlew test assembleRelease   # → app/build/outputs/apk/release/app-release.apk
```

Installer le build **release** sur la box : en debug, l'app est ~50× plus lente (le
chargement des horaires TEC passe de 0,4 s à 20 s).

## Secrets

Les secrets ne sont pas dans l'APK (dépôt et releases publics). Fichier `secrets.properties`,
jamais dans ce dépôt :

```properties
tec.apiKey=…                          # clé Belgian Mobility (abonnement Standard gratuit), temps réel TEC
camera.porte=rtsps://…:7441/…?enableSrtp   # URLs RTSPS UniFi Protect (contiennent le jeton)
camera.sas=rtsps://…:7441/…?enableSrtp
nuki.token=…                          # jeton de l'API HTTP du bridge Nuki (état de la porte)
nukiweb.token=…                       # jeton Nuki Web, lecture seule du journal (scope smartlock.log) : qui a ouvert
```

À déposer une fois sur la box, puis redémarrer l'app :

```bash
adb shell content write --uri content://be.lghs.lab.secrets/secrets < secrets.properties
adb shell am force-stop be.lghs.lab && adb shell am start -n be.lghs.lab/.MainActivity
```

Le fichier va dans le stockage privé de l'app (le stockage partagé `Android/data` n'est pas
accessible à adb sur la box) et survit aux mises à jour. Seul adb peut l'écrire, personne ne
peut le relire par ce biais. Pour changer une valeur, renvoyer le fichier complet.

En dev, les mêmes clés dans `local.properties` (ignoré par git) servent de valeurs par défaut,
compilées dans l'APK local. Sans `nuki.token`, la tuile Porte affiche « Nuki ? ».

## Release (GitHub Actions)

Le workflow [`android.yml`](.github/workflows/android.yml) compile et teste chaque push. Pour
publier, créer une release `vX.Y.Z` sur github.com (cible `main`, pas en pre-release) : le
workflow compile l'APK signé avec la clé release et l'ajoute à la release. Ou en ligne de
commande, le workflow crée alors la release lui-même :

```bash
git tag v1.0.4 && git push origin v1.0.4
```

`versionCode` est dérivé du tag (majeur×10000 + mineur×100 + patch, mineur et patch < 100) :
chaque tag doit être plus grand que le précédent, sinon Android refuse la mise à jour. Ne poser
les tags que sur `main`.

Secrets du dépôt (Settings → Secrets and variables → Actions) : `RELEASE_KEYSTORE_BASE64`
(keystore encodé en base64), `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD`. **Ne jamais perdre ce keystore** : un APK signé avec une autre clé ne
peut pas mettre à jour l'app installée (il faut désinstaller). Pour signer en local avec la même
clé : `release.storeFile`, `release.storePassword`, `release.keyAlias`, `release.keyPassword`
dans `local.properties`. Sans clé, le build release est signé avec la clé debug.

### Mise à jour automatique

L'app interroge l'API GitHub (dernière release, 12 appels/h sur les 60 autorisés par IP) une
minute après son démarrage puis toutes les 5 min. Si le tag est plus récent que la version
installée, elle télécharge l'APK de la release, vérifie le paquet, la version et la signature
(même clé), l'installe et se relance. Les brouillons et pre-releases sont ignorés. À autoriser
une fois sur la box :

```bash
adb shell appops set be.lghs.lab REQUEST_INSTALL_PACKAGES allow
```

Sans confirmation à l'écran à partir d'Android 12, à deux conditions : l'app installée a été
installée par elle-même (pas par `adb install`) et déclare `UPDATE_PACKAGES_WITHOUT_USER_ACTION`
(depuis la v1.0.3). Sinon Android affiche une confirmation (OK à la télécommande) ; c'est le cas
de la première mise à jour après un `adb install`. Une box installée avec un APK signé par une
autre clé (clé debug) ne se met pas à jour : la désinstaller une fois, puis installer l'APK de
la release. Les builds debug ne se mettent jamais à jour. Journal : `adb logcat -s Updater`.

Aperçu d'un changement sur la box sans toucher à l'app en place : `./gradlew assembleRelease -Ppreview`
installe à côté une app `be.lghs.lab.preview` (secrets à envoyer à
`content://be.lghs.lab.preview.secrets/secrets`, mise à jour automatique désactivée, `dashboard/`
de la branche au lieu de celui de `main`). La
désinstaller ensuite (`adb uninstall be.lghs.lab.preview`) et relancer
`adb shell cmd package set-home-activity be.lghs.lab/.MainActivity`.

La version installée est affichée en permanence en bas à gauche de l'écran : `v1.0.3` pour une
release, suffixe `-dev` pour un build local (sans tag), `debug` pour un build debug.

Réglages locaux (moOde, bridge Nuki, météo) : `app/src/main/java/be/lghs/lab/Config.kt`.

## Arrêts TEC et trains SNCB

**À modifier : [`dashboard/transport.json`](dashboard/transport.json)**, directement sur
GitHub. L'app le relit au démarrage puis toutes les heures, sans réinstallation.

- `tec.stops` : quais TEC (`stop_id` du GTFS, un quai = un sens). `lines` : lignes à afficher
  à ce quai → libellé de destination ; une ligne absente n'est pas affichée. Ordre = priorité :
  un bus passant par plusieurs quais est affiché au premier où sa ligne est listée.
  Tram : quais `L1T…`/`L2T…` (un par sens), ligne `T1` (ex. `L2Tcurt2`, Curtius → Coronmeuse).
  Le temps réel TEC ne publie le tram que par moments : il est affiché à l'horaire théorique
  (`tec_planned_trips.csv` et `tec_services.csv`, générés eux aussi par l'Action).
- `sncb.routes` : trains directs entre deux gares (noms
  [iRail](https://api.irail.be/stations/?format=json&lang=fr)).
- `minutesFromSpace` (quai ou trajet, optionnel) : minutes pour aller du space au quai ou à la
  gare. `travelMode` : `"bike"` pour y aller à vélo (Guillemins), à pied par défaut ; picto à
  côté du chrono. Un départ qu'on n'a plus le temps d'attraper est masqué ; chrono (temps avant
  le départ) en jaune s'il faut partir maintenant (2 min de marge), en vert si on a le temps.
  Valeurs calculées avec l'itinéraire piéton OpenStreetMap
  ([OSRM](https://routing.openstreetmap.de)) depuis Rue de la Loi 16, arrondies au-dessus.
  Pour les trains, en plus des `departuresPerRoute` atteignables.

Trouver un quai : `stops.txt` du [GTFS TEC](https://opendata.tec-wl.be/Current%20GTFS/).

Le temps réel vient du flux GTFS-RT TEC publié par Belgian Mobility
(`api-management-opendata-production.azure-api.net/api/gtfs/feed/tec/rt/trip-update?format=protobuf`,
~4 Mo pour toute la Wallonie, seules nos courses sont décodées). Clé `tec.apiKey` envoyée dans
l'en-tête `bmc-partner-key` : abonnement Standard gratuit sur le
[portail Belgian Mobility](https://api-management-opendata-production.developer.azure-api.net/apis),
12 000 appels par jour (l'app en fait 2 880). Sans clé, le quota anonyme partagé saute en
quelques heures. Quota dépassé : l'app attend le délai `Retry-After` du serveur.
Le flux ne donne que les retards observés aux arrêts déjà passés : pour les arrêts suivants,
l'app reprend le dernier retard observé. Un bus sans aucune mesure n'est pas affiché.
Temps réel indisponible : le tram reste affiché à l'horaire théorique, avec un message.
Le flux ne contient que des retards : l'app a besoin de l'horaire théorique des quais. La GitHub Action [`dashboard-tec.yml`](.github/workflows/dashboard-tec.yml) le
régénère (`dashboard/tec_*.csv`, `generated.json`, **à ne pas éditer**) à chaque modification
de `transport.json` et chaque lundi. Après un push, attendre la fin de l'Action (onglet
Actions) : sans horaires, les bus d'un nouveau quai n'apparaissent pas.

L'app garde en cache la dernière version valide et embarque `dashboard/` comme valeurs par
défaut. En local : `python3 tools/extract_tec_schedule.py [TEC-GTFS.zip]`.

## Installation sur la box (launcher)

L'app se déclare écran d'accueil (`HOME`) : elle démarre à l'allumage et sur la touche Home.
Première installation (box du LgHS : `172.16.43.244`, autoriser le Mac à l'écran à la première
connexion), avec l'APK de la dernière release GitHub ou un build local signé avec la clé
release :

```bash
adb connect <ip-de-la-box>
adb install LittleAndroidBrother-X.Y.Z.apk
adb shell cmd package set-home-activity be.lghs.lab/.MainActivity
adb shell appops set be.lghs.lab SYSTEM_ALERT_WINDOW allow
adb shell appops set be.lghs.lab REQUEST_INSTALL_PACKAGES allow
adb shell content write --uri content://be.lghs.lab.secrets/secrets < secrets.properties
adb shell am force-stop be.lghs.lab && adb shell am start -n be.lghs.lab/.MainActivity
```

Les mises à jour suivantes se font seules (voir « Mise à jour automatique »).

Sur **Android TV / Google TV**, le launcher d'origine a une priorité système et garde la
touche Home : il faut le désactiver (réversible avec `pm enable`).

```bash
# Android TV
adb shell pm disable-user --user 0 com.google.android.tvlauncher
# Google TV
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
```

Secours si l'app n'est pas launcher : démarrage au boot, qui demande depuis Android 10
l'autorisation d'affichage par-dessus les autres apps :

```bash
adb shell appops set be.lghs.lab SYSTEM_ALERT_WINDOW allow
```

**Sortir vers les réglages Android** : touche Menu/Réglages de la télécommande, ou appui
long sur OK. La touche Retour ne quitte pas l'écran d'accueil.

## Sources de données

| Donnée | Source | Rafraîchissement |
|---|---|---|
| Caméras | UniFi Protect, RTSP (port 7447, converti depuis l'URL RTSPS) | continu |
| Porte | Bridge Nuki, `/lockState` (vert : verrouillée et fermée, sinon cadre rouge ; son `res/raw/porte.mp3` une fois après 5 min hors de cet état) | 5 s |
| Accueil | Journal [Nuki Web](https://web.nuki.io) de « HS Rue » (le bridge local ne dit pas qui a ouvert) : à chaque ouverture par l'app ou le clavier, « WELCOME » + nom de l'autorisation Nuki en plein écran, avec étincelles (~7 s). Journal lu seulement quand le bridge voit la porte se déverrouiller ou s'ouvrir (au plus 6 lectures sur une minute, arrêt dès que le nom est trouvé). Ouvertures manuelles, bouton de la serrure et actions automatiques ignorés ; pas de rejeu de l'historique au démarrage, ni d'annonce de plus de 3 min | à chaque ouverture |
| Livraison | [lghs.be/deliveroo](https://lghs.be/deliveroo/?json) : code livreur, décompte, « proche » en évidence avec le son `res/raw/deliveroo.mp3` (une fois par commande) ; commande livrée masquée 15 min après `livraison_estimee` | 15 s |
| Musique | moOde : MPD (`idle`) + renderers Spotify/AirPlay/Deezer | instantané / 2 s |
| Bus | GTFS-RT TEC via Belgian Mobility (retards observés) + horaires générés | 30 s |
| Trains | [iRail](https://api.irail.be), trajet par trajet, 3 essais à 5 s d'écart ; heure réelle (retard compris) ; train supprimé barré, le suivant du même trajet juste en dessous (« ↳ ») ; derniers trains gardés en cas d'erreur, même après un redémarrage (`trains.json`), « pas à jour depuis » après 5 min | 60 s |
| Météo | [Open-Meteo](https://open-meteo.com) ; sans commande Deliveroo, carte agrandie avec la pluie des 2 prochaines heures au quart d'heure (mm prévus) | 10 min |
| Statut du space | [SpaceAPI](https://spaceapi.lghs.be/) : feu tricolore Fermé / Membres / Ouvert (`open`, `open_to_visitors`) | 60 s |
| Arrêts / trajets | `dashboard/` de ce dépôt | 1 h |
| Mise à jour de l'app | Releases GitHub de ce dépôt | 5 min |

À 13:37, l'heure passe en vert terminal.
