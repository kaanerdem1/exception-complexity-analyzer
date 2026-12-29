# Canlı coop kaynak ağacı (referans)

Bu klasörün **kökünde** masaüstündeki `system-code-analyzer-coop-branch@ee3a725afc1` içeriği olmalı:

- `pom.xml`
- `src/main/java/...`
- `src/main/resources/config/...`

Cloud agent bu ağacı görünce `scripts/diff-coop-snapshot.sh` ile `../..` (repo kök `src/`) karşılaştırılır.

**Şu an:** Klasör boş / senkron bekleniyor. Ekledikten sonra:

```bash
git add docs/system-code-analyzer-coop-branch
git commit -m "Add coop prod snapshot under docs"
git push origin main
```

Sonra agent’a “coop snapshot hazır” yazın.