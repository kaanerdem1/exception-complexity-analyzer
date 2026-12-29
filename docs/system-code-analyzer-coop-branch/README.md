# Canlı coop kaynak ağacı (referans)

Bu klasörün **kökünde** masaüstü/coop projesi olmalı (`pom.xml` + `src/`). Agent, burayı okuyup repo **kök** `src/` ile kıyaslar.

## Mac → Cloud Agent görünürlüğü

Cloud Agent **senin diskini görmez**. Yalnızca **GitHub’a push** ettiğin commit’ler VM’de `git pull` ile gelir.

Mac’te (`/Users/kaanerdem/developer/exception-complexity-analyzer`):

```bash
ls -la docs/
ls docs/system-code-analyzer-coop-branch/pom.xml   # veya projeyi koyduğun alt klasör
git status
```

`Untracked` / `docs/...` görünüyorsa:

```bash
# İç içe .git varsa önce kaldırın (yoksa git add etmez)
rm -rf docs/system-code-analyzer-coop-branch/.git

# target/ kopyalamayın
git add docs/system-code-analyzer-coop-branch
git commit -m "Add coop prod snapshot under docs"
git push origin main
```

Push sonrası agent’ta “hazır” yazın.

**Not:** Projeyi `docs/` köküne doğrudan koyduysanız (`docs/pom.xml` gibi), tam yolu agent’a yazın; `diff-coop-snapshot.sh` yolu güncellenir.