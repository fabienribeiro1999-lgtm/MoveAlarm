# MoveAlarm

Application Android qui sonne quand vous arrêtez de marcher et se tait quand vous repartez.
Kotlin, Jetpack Compose, Android 8.0 (API 26) et plus. Aucun serveur, aucun GPS.

## Obtenir l'APK

**Android Studio**

1. Décompresser l'archive, puis *File > Open* sur le dossier `MoveAlarm`.
2. Attendre la synchronisation Gradle (téléchargements au premier lancement).
3. Brancher le téléphone (débogage USB activé) et cliquer sur *Run*, ou *Build > Build APK(s)*.

**Ligne de commande** (JDK 17 ou 21 et SDK Android 35)

    ./gradlew testDebugUnitTest assembleDebug

L'APK se trouve dans `app/build/outputs/apk/debug/app-debug.apk`.

**Sans rien installer** : déposer le contenu du dossier dans un dépôt GitHub, y compris `.github`.
L'action *APK* lance les tests et met l'APK à disposition dans l'onglet *Actions*.

## Comment la détection fonctionne

| Fichier | Rôle |
|---|---|
| `sensors/SensorRepository.kt` | Lit STEP_DETECTOR, STEP_COUNTER et l'accéléromètre |
| `detection/StepDetector.kt` | Reconnaît une marche régulière dans l'accéléromètre |
| `detection/InactivityMonitor.kt` | Décide : en marche, arrêté, alarme coupée |
| `alarm/AlarmManager.kt` | Sonnerie, volume, vibration |
| `service/MovementDetectionService.kt` | Service au premier plan qui relie le tout |
| `settings/SettingsRepository.kt` | Réglages enregistrés |
| `ui/MainScreen.kt`, `ui/SettingsScreen.kt`, `ui/Theme.kt` | Interface |

- **STEP_DETECTOR est prioritaire** : un seul de ses pas suffit à prouver la marche.
- **L'accéléromètre le complète** : Android autorise STEP_DETECTOR à livrer un pas avec environ 2 s de
  retard, trop pour un délai de 1 s. Il faut au moins deux pas réguliers : un choc isolé ne compte pas.
- **STEP_COUNTER** affiche le total de la session et sert de secours si STEP_DETECTOR manque.
- **Le gyroscope n'est pas utilisé** : il consomme davantage et n'apporte rien à la détection des pas.
- **Rien ne sonne avant les premiers pas**, pour laisser le temps de ranger le téléphone.

Le filtrage *Équilibré* (par défaut) peut ajouter jusqu'à 0,5 s au délai si vous marchez lentement ou
bougez encore. *Réactif* n'ajoute rien, *Tolérant* ajoute jusqu'à 1,5 s.

## Autorisations

| Autorisation | Raison |
|---|---|
| ACTIVITY_RECOGNITION | Lire les capteurs de pas (demandée dès Android 10) |
| POST_NOTIFICATIONS | Notification de surveillance (demandée dès Android 13) |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_HEALTH | Fonctionner en arrière-plan |
| WAKE_LOCK | Garder le processeur actif écran éteint |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | Proposer l'exemption de batterie |
| VIBRATE | Vibrer |

Google Play n'accepte REQUEST_IGNORE_BATTERY_OPTIMIZATIONS que si elle est justifiée.

## À vérifier sur le téléphone

Les tests automatiques rejouent des signaux synthétiques. Ils ne remplacent pas ces essais réels :

1. Marcher 2 minutes : aucune alarme.
2. S'arrêter : alarme après 1 à 1,5 s.
3. Repartir : l'alarme se coupe après 1 à 3 pas.
4. Verrouiller l'écran et refaire 1 à 3, puis attendre 15 minutes et recommencer.
5. Refaire 1 à 3 téléphone en poche.
6. Rester immobile 2 minutes, vibration activée : l'alarme ne doit pas se couper seule.
7. Capteur absent : l'application affiche un message et ne démarre pas.

| Problème | Réglage à essayer |
|---|---|
| Sonne alors que vous marchez | Sensibilité *Élevée* ou filtrage *Tolérant* |
| Se coupe alors que vous êtes immobile | Sensibilité *Faible* ou vibration désactivée |
| S'interrompt écran éteint | *Autoriser en arrière-plan*, puis réglages batterie du fabricant |

## Limites

- Certains fabricants (Xiaomi, Huawei, Oppo, Samsung…) peuvent suspendre les capteurs ou arrêter le
  service malgré ces précautions. L'application signale un accéléromètre muet et tente de le relancer,
  mais aucun fonctionnement ne peut être garanti dans ce cas.
- Secouer le téléphone en rythme peut passer pour une marche.
- La surveillance garde le processeur actif : elle consomme de la batterie. Arrêtez-la après la marche.
