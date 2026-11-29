// App Android das TVs: oferece sempre a versão mais nova do APK em /app e /api/app/versao.
// A versão vem de dois lugares: a que acompanha o sistema (public/downloads) e a que o fornecedor
// publica no servidor de licenças (baixada e conferida a cada 6 horas para data/app).
const fs = require('fs');
const path = require('path');
const { apkInfo, PACOTE_TV } = require('./apk-info');

module.exports = function createAppTv({ DATA_DIR, licenca }) {
  const EMBUTIDO = path.join(__dirname, 'public', 'downloads', 'painel-tv.apk');
  const DIR = path.join(DATA_DIR, 'app');
  const BAIXADO = path.join(DIR, 'painel-tv.apk');
  fs.mkdirSync(DIR, { recursive: true });
  const estado = { ultimaVerificacao: null, erro: null };

  const cache = new Map();
  function info(arq) {
    try {
      const st = fs.statSync(arq), k = arq + ':' + st.mtimeMs;
      if (!cache.has(k)) cache.set(k, apkInfo(arq));
      return { ...cache.get(k), arquivo: arq };
    } catch { return null; }
  }
  function melhor() {
    const a = info(EMBUTIDO), b = info(BAIXADO);
    if (!a || !b) return a || b;
    return b.versionCode > a.versionCode ? b : a;
  }

  async function sincronizar() {
    const cred = licenca.credenciais();
    if (!cred) return;
    const corpo = JSON.stringify({ chave: cred.chave, instalacao: cred.instalacao });
    const opts = { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: corpo };
    try {
      const r = await fetch(`${cred.servidor}/api/v1/app-tv`, { ...opts, signal: AbortSignal.timeout(20000) });
      estado.ultimaVerificacao = Date.now();
      if (r.status === 404) { estado.erro = null; return; } // fornecedor ainda não publicou nenhuma versão
      const meta = await r.json();
      if (!r.ok) throw new Error(meta.erro || `HTTP ${r.status}`);
      const atual = melhor();
      if (atual && meta.versionCode <= atual.versionCode) { estado.erro = null; return; }
      const d = await fetch(`${cred.servidor}/api/v1/app-tv/apk`, { ...opts, signal: AbortSignal.timeout(300000) });
      if (!d.ok) throw new Error(`download HTTP ${d.status}`);
      const buf = Buffer.from(await d.arrayBuffer());
      const i = apkInfo(buf);
      if (i.pacote !== PACOTE_TV || i.versionCode !== meta.versionCode || i.sha256 !== meta.sha256) throw new Error('APK recebido não confere');
      fs.writeFileSync(BAIXADO + '.tmp', buf);
      fs.renameSync(BAIXADO + '.tmp', BAIXADO);
      estado.erro = null;
      console.log(`[app TV] nova versão ${i.versionName} baixada do servidor de licenças`);
    } catch (e) {
      estado.erro = e.message;
      console.error('[app TV]', e.message);
    }
  }

  function start() {
    setTimeout(sincronizar, 30 * 1000);
    setInterval(sincronizar, (Number(process.env.APP_TV_INTERVALO_MIN) || 360) * 60 * 1000);
  }

  return { melhor, sincronizar, start, estado };
};
