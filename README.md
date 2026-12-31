# Guided Debloat
Apri la cartella in Android Studio (Ladybug+), lascia fare il Gradle sync (il wrapper viene rigenerato da AS), Run.
Database: assets/packages.json (fallback) + aggiornamento da URL (default: UAD-NG uad_lists.json, GPL-3.0).
Schema proprio alternativo: array JSON di {id, brand, category, safety, description}.

## Pubblicazione GitHub

- Versione corrente: **7.8.1**
- Storico delle versioni: [CHANGELOG.md](CHANGELOG.md)
- Licenza: [GPL-3.0](LICENSE). Chi riusa o modifica il codice deve mantenere il progetto open source secondo i termini della licenza.
- La chiave di firma e le sue password non sono incluse: per compilare una release occorre configurare una propria firma in `keystore.properties` (file escluso da Git).
- Alcuni asset binari non sono inclusi nello snapshot sorgente: vedi [ASSETS.md](ASSETS.md).
