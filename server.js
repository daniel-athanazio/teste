// Painel de Anúncios — servidor
// Pode rodar num computador da loja (rede local) ou num servidor na nuvem (acesso pela internet).
const express = require('express');
const multer = require('multer');
const QRCode = require('qrcode');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const seg = require('./seguranca');

const PORT = Number(process.env.PORT) || 8080;
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, 'data');
const MEDIA_DIR = path.join(DATA_DIR, 'media');
const DB_FILE = path.join(DATA_DIR, 'anuncios.json');
const CONFIG_FILE = path.join(DATA_DIR, 'config.json');

fs.mkdirSync(MEDIA_DIR, { recursive: true });

// ---------- persistência simples em JSON ----------
function readJson(file, fallback) {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return fallback; }
}
function writeJson(file, data) {
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(data, null, 2));
  fs.renameSync(tmp, file);
}

const config = readJson(CONFIG_FILE, {});
if (!config.token || config.token.length < 20) config.token = crypto.randomBytes(16).toString('base64url'); // link de envio pelo celular
if (!config.segredo) config.segredo = crypto.randomBytes(32).toString('hex');   // assina as sessões
if (!config.defaultImageSeconds) config.defaultImageSeconds = 10;
const saveConfig = () => writeJson(CONFIG_FILE, config);
saveConfig();

let ads = readJson(DB_FILE, []);
const saveAds = () => writeJson(DB_FILE, ads);

// ---------- módulos ----------
const sessoes = seg.sessoes(config);
const licenca = require('./licenca')({ DATA_DIR });
const telas = require('./telas')({ DATA_DIR, config, saveConfig });

// ---------- utilidades ----------
function lanIp() {
  const nets = os.networkInterfaces();
  const candidates = [];
  for (const name of Object.keys(nets)) {
    for (const n of nets[name] || []) {
      if (n.family === 'IPv4' && !n.internal) candidates.push(n.address);
    }
  }
  return candidates.find(a => /^192\.168\./.test(a)) ||
         candidates.find(a => /^10\./.test(a)) ||
         candidates.find(a => /^172\.(1[6-9]|2\d|3[01])\./.test(a)) ||
         candidates[0] || 'localhost';
}
// Endereço usado nos QR codes e mostrado no painel: o público (nuvem/domínio) ou o da rede local
const baseUrl = () => (config.urlPublica || process.env.PUBLIC_URL || `http://${lanIp()}:${PORT}`).replace(/\/$/, '');

// ---------- controle de acesso ----------
const tokenTela = req => req.get('x-tela') || seg.lerCookie(req, 'tela') || req.query.t;
const tokenEnvio = req => req.get('x-token') || req.query.k;

function exigeAdmin(req, res, next) {
  if (sessoes.valida(req)) return next();
  res.status(401).json({ erro: 'Sessão expirada. Faça login novamente.', login: true });
}
// painel logado OU link de envio pelo celular (só pode enviar anúncios)
function exigeEnvio(req, res, next) {
  if (sessoes.valida(req) || seg.igual(tokenEnvio(req), config.token)) return next();
  res.status(401).json({ erro: 'Link de envio inválido. Escaneie o QR code novamente.' });
}
function exigeLicenca(req, res, next) {
  if (licenca.valida()) return next();
  res.status(402).json({ erro: licenca.estado().motivo || 'Licença inválida', licenca: false });
}

// Ativo agora? (respeita data/hora de início e fim, e o liga/desliga)
function isActive(ad, now = Date.now()) {
  if (!ad.ativo) return false;
  if (ad.inicio && new Date(ad.inicio).getTime() > now) return false;
  if (ad.fim && new Date(ad.fim).getTime() < now) return false;
  return true;
}
// Exibe nesta tela? (lista vazia = todas as telas)
const paraTela = (ad, telaId) => !ad.telas || !ad.telas.length || ad.telas.includes(telaId);

const COR = /^#[0-9a-fA-F]{6}$/;

function sanitizeFields(body, ad) {
  if (body.titulo !== undefined) ad.titulo = String(body.titulo).slice(0, 120);
  if (body.inicio !== undefined) ad.inicio = body.inicio || null;
  if (body.fim !== undefined) ad.fim = body.fim || null;
  if (body.duracao !== undefined) {
    const d = Number(body.duracao);
    ad.duracao = Number.isFinite(d) && d > 0 ? Math.min(d, 3600) : 0; // 0 = vídeo inteiro / padrão
  }
  if (body.ativo !== undefined) ad.ativo = body.ativo === true || body.ativo === 'true' || body.ativo === 'on';
  // em quais telas aparece ([] = todas)
  if (body.telas !== undefined) {
    let t = body.telas;
    if (typeof t === 'string') { try { t = JSON.parse(t || '[]'); } catch { t = []; } }
    const validas = new Set(telas.ids());
    ad.telas = Array.isArray(t) ? [...new Set(t.map(String))].filter(id => validas.has(id)) : [];
  }
  // anúncios de texto
  if (body.texto !== undefined) ad.texto = String(body.texto).slice(0, 1000);
  if (body.corFundo !== undefined && COR.test(body.corFundo)) ad.corFundo = body.corFundo;
  if (body.corTexto !== undefined && COR.test(body.corTexto)) ad.corTexto = body.corTexto;
  if (body.tamanho !== undefined && ['P', 'M', 'G'].includes(body.tamanho)) ad.tamanho = body.tamanho;
  // legenda exibida sobre a imagem/vídeo (posts de redes sociais)
  if (body.legenda !== undefined) ad.legenda = String(body.legenda).slice(0, 300);
  return ad;
}

// ---------- upload ----------
const ALLOWED = /^(image\/(jpeg|png|gif|webp|bmp)|video\/(mp4|webm|ogg|quicktime|x-m4v))$/;
const IMG_EXT = /\.(jpe?g|png|gif|webp|bmp)$/i;
const VID_EXT = /\.(mp4|webm|ogv|mov|m4v)$/i;
const isVideo = f => f.mimetype.startsWith('video/') || VID_EXT.test(f.originalname);
const upload = multer({
  storage: multer.diskStorage({
    destination: MEDIA_DIR,
    filename: (req, file, cb) => {
      const ext = (path.extname(file.originalname) || '').toLowerCase().replace(/[^.a-z0-9]/g, '');
      cb(null, Date.now() + '-' + crypto.randomBytes(12).toString('hex') + ext);
    },
  }),
  limits: { fileSize: 1024 * 1024 * 1024 }, // 1 GB por arquivo
  fileFilter: (req, file, cb) => cb(null, ALLOWED.test(file.mimetype) || IMG_EXT.test(file.originalname) || VID_EXT.test(file.originalname)),
});

// ---------- app ----------
const app = express();
// atrás de um proxy HTTPS (nuvem): usa o IP real do visitante e marca cookies como Secure
if (process.env.TRUST_PROXY) app.set('trust proxy', Number(process.env.TRUST_PROXY) || 1);
app.disable('x-powered-by');
app.use((req, res, next) => {
  res.set({ 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', 'X-Frame-Options': 'SAMEORIGIN' });
  next();
});
app.use(express.json({ limit: '1mb' }));
app.use(express.static(path.join(__dirname, 'public'), { index: false }));

// Arquivos de mídia: só para o painel logado ou para telas cadastradas
app.use('/media', (req, res, next) => {
  if (sessoes.valida(req) || telas.autenticar(tokenTela(req))) return next();
  res.status(401).end();
}, express.static(MEDIA_DIR, { maxAge: '7d' }));

app.get('/', (req, res) => res.redirect('/admin.html'));

// O app Android "Painel TV" usa este endereço para achar o servidor na rede local
app.get('/api/descoberta', (req, res) => res.json({ app: 'painel-anuncios', versao: require('./package.json').version }));

// App Android das TVs: download em http://<servidor>/app e versão atual (usada pela atualização automática)
const appTv = require('./app-tv')({ DATA_DIR, licenca });
app.get(['/app', '/apk'], (req, res) => {
  const m = appTv.melhor();
  if (!m) return res.status(404).send('App ainda não disponível neste servidor.');
  res.download(m.arquivo, 'painel-tv.apk', { headers: { 'Content-Type': 'application/vnd.android.package-archive' } });
});
app.get('/api/app/versao', (req, res) => {
  const m = appTv.melhor();
  if (!m) return res.status(404).json({ erro: 'App não disponível' });
  res.set('Cache-Control', 'no-store');
  res.json({ versionCode: m.versionCode, versionName: m.versionName, sha256: m.sha256, tamanho: m.tamanho, url: '/app' });
});
app.get('/tv', (req, res) => res.redirect('/tv.html'));
app.get('/admin', (req, res) => res.redirect('/admin.html'));

// ===== login e configuração inicial =====
app.get('/api/sessao', (req, res) => {
  const l = licenca.estado();
  res.json({ configurado: !!config.senhaHash, logado: sessoes.valida(req), licencaValida: l.valida, semConfigLicenca: l.semConfig });
});

// Primeira configuração: exige uma chave de licença válida + cria a senha
app.post('/api/configurar', seg.limite(10, 15 * 60 * 1000), async (req, res) => {
  if (config.senhaHash) return res.status(400).json({ erro: 'O sistema já foi configurado. Faça login.' });
  const { chave, senha } = req.body || {};
  if (!senha || String(senha).length < 8) return res.status(400).json({ erro: 'A senha precisa ter pelo menos 8 caracteres.' });
  try { await licenca.ativar(chave); } catch (e) { return res.status(400).json({ erro: e.message }); }
  config.senhaHash = seg.hashSenha(senha); saveConfig();
  sessoes.criar(req, res);
  res.json({ ok: true });
});

app.post('/api/login', seg.limite(8, 15 * 60 * 1000), (req, res) => {
  if (!config.senhaHash) return res.status(400).json({ erro: 'Sistema ainda não configurado.' });
  if (!seg.confereSenha((req.body || {}).senha, config.senhaHash)) return res.status(401).json({ erro: 'Senha incorreta.' });
  sessoes.criar(req, res);
  res.json({ ok: true });
});
app.post('/api/logout', (req, res) => { sessoes.encerrar(req, res); res.json({ ok: true }); });

app.put('/api/senha', exigeAdmin, seg.limite(8, 15 * 60 * 1000), (req, res) => {
  const { atual, nova } = req.body || {};
  if (!seg.confereSenha(atual, config.senhaHash)) return res.status(400).json({ erro: 'Senha atual incorreta.' });
  if (!nova || String(nova).length < 8) return res.status(400).json({ erro: 'A nova senha precisa ter pelo menos 8 caracteres.' });
  config.senhaHash = seg.hashSenha(nova);
  config.versaoSessao = (config.versaoSessao || 0) + 1; // desconecta as outras sessões
  saveConfig();
  sessoes.criar(req, res);
  res.json({ ok: true });
});

// ===== licença =====
app.get('/api/licenca', exigeAdmin, (req, res) => res.json({ ...licenca.estado(), telasEmUso: telas.total() }));
app.post('/api/licenca', exigeAdmin, async (req, res) => {
  try { res.json(await licenca.ativar((req.body || {}).chave)); } catch (e) { res.status(400).json({ erro: e.message }); }
});
app.post('/api/licenca/renovar', exigeAdmin, async (req, res) => res.json(await licenca.renovar()));

// ===== informações do painel =====
app.get('/api/info', exigeAdmin, async (req, res) => {
  const uploadUrl = `${baseUrl()}/upload.html?k=${config.token}`;
  const tvUrl = `${baseUrl()}/tv`;
  const adminUrl = `${baseUrl()}/admin.html`;
  res.json({
    uploadUrl, tvUrl, adminUrl,
    urlPublica: config.urlPublica || '', urlPublicaEnv: process.env.PUBLIC_URL || '',
    defaultImageSeconds: config.defaultImageSeconds,
    alertas: config.alertas,
    qrUpload: await QRCode.toDataURL(uploadUrl, { margin: 1, width: 320 }),
    qrAdmin: await QRCode.toDataURL(adminUrl, { margin: 1, width: 320 }),
  });
});

app.put('/api/config', exigeAdmin, (req, res) => {
  const b = req.body || {};
  const d = Number(b.defaultImageSeconds);
  if (Number.isFinite(d) && d > 0) config.defaultImageSeconds = Math.min(d, 3600);
  if (b.urlPublica !== undefined) {
    const u = String(b.urlPublica).trim().replace(/\/$/, '');
    if (u && !/^https?:\/\/[^\s/]+$/.test(u)) return res.status(400).json({ erro: 'Endereço inválido. Ex.: https://anuncios.minhaloja.com.br' });
    config.urlPublica = u;
  }
  saveConfig();
  res.json({ ok: true });
});
// gera um novo link/QR de envio (o antigo para de funcionar)
app.post('/api/config/novo-link', exigeAdmin, (req, res) => {
  config.token = crypto.randomBytes(16).toString('base64url'); saveConfig(); res.json({ ok: true });
});

// ===== telas =====
// A TV pede um código para ser cadastrada
app.post('/api/telas/parear', seg.limite(20, 60 * 60 * 1000), (req, res) => res.json(telas.iniciarPareamento(req)));
app.get('/api/telas/parear/:id', seg.limite(1500, 60 * 60 * 1000), (req, res) => {
  const r = telas.statusPareamento(req.params.id, req.query.s);
  if (r.status === 'aprovado') seg.setCookie(req, res, 'tela', r.token, 400 * 24 * 3600);
  res.json(r);
});
app.post('/api/telas/aprovar', exigeAdmin, (req, res) => {
  try { res.json(telas.aprovar(req.body.codigo, req.body.nome, licenca.maxTelas())); }
  catch (e) { res.status(400).json({ erro: e.message }); }
});
function tituloExibindo(id) {
  const a = ads.find(x => x.id === id);
  return a ? a.titulo : ({ clima: 'Previsão do tempo', noticia: 'Notícias' }[id] || null);
}
app.get('/api/telas', exigeAdmin, (req, res) => {
  res.json({
    telas: telas.lista().map(t => ({ ...t, exibindoTitulo: tituloExibindo(t.exibindo) })),
    alertas: telas.alertas(), horario: config.alertas, maxTelas: licenca.maxTelas(),
    appDisponivel: (appTv.melhor() || {}).versionName || null,
  });
});
app.get('/api/telas/nomes', exigeEnvio, (req, res) => res.json(telas.nomes()));
app.put('/api/telas/horario', exigeAdmin, (req, res) => { telas.setHorario(req.body || {}); res.json(config.alertas); });
app.put('/api/telas/:id', exigeAdmin, (req, res) => {
  try { res.json(telas.atualizar(req.params.id, req.body || {})); } catch (e) { res.status(404).json({ erro: e.message }); }
});
app.delete('/api/telas/:id', exigeAdmin, (req, res) => {
  telas.remover(req.params.id);
  for (const a of ads) if (a.telas && a.telas.includes(req.params.id)) a.telas = a.telas.filter(x => x !== req.params.id);
  saveAds();
  res.json({ ok: true });
});

// ===== anúncios =====
app.get('/api/anuncios', exigeAdmin, (req, res) => {
  const now = Date.now();
  res.json(ads.map(a => ({ ...a, ativoAgora: isActive(a, now) })));
});

// Playlist da TV: só para telas cadastradas e com licença válida
app.get('/api/playlist', (req, res) => {
  res.set('Cache-Control', 'no-store');
  const tela = telas.autenticar(tokenTela(req));
  if (!tela) return res.status(401).json({ erro: 'Tela não cadastrada', parear: true });
  telas.registrarContato(tela, req, req.query.exibindo);
  if (!licenca.valida()) return res.status(402).json({ erro: licenca.estado().motivo, licenca: false });
  if (!telas.dentroDoLimite(tela, licenca.maxTelas())) {
    return res.status(402).json({ erro: 'Esta tela passou do limite de telas da licença.', licenca: false });
  }
  const now = Date.now();
  res.json({
    geradoEm: now,
    tela: { id: tela.id, nome: tela.nome },
    itens: ads.filter(a => isActive(a, now) && paraTela(a, tela.id)).map(a => ({
      id: a.id,
      tipo: a.tipo,
      url: a.arquivo ? '/media/' + a.arquivo : null,
      duracao: a.duracao || (a.tipo === 'video' ? 0 : config.defaultImageSeconds),
      texto: a.texto, corFundo: a.corFundo, corTexto: a.corTexto, tamanho: a.tamanho,
      legenda: social.config().mostrarLegenda !== false ? a.legenda : '',
      origem: a.origem,
      v: a.atualizadoEm,
    })),
    info: info.paraTv(),
  });
});

app.post('/api/anuncios', exigeEnvio, exigeLicenca, upload.array('arquivos', 50), (req, res) => {
  if (!req.files || !req.files.length) {
    return res.status(400).json({ erro: 'Nenhum arquivo de imagem ou vídeo válido foi recebido.' });
  }
  const created = req.files.map(f => {
    const ad = sanitizeFields(req.body, {
      id: crypto.randomUUID(),
      titulo: '',
      arquivo: f.filename,
      nomeOriginal: f.originalname,
      tipo: isVideo(f) ? 'video' : 'imagem',
      tamanho: f.size,
      inicio: null,
      fim: null,
      duracao: 0,
      telas: [],
      ativo: true,
      criadoEm: Date.now(),
    });
    if (!ad.titulo) ad.titulo = f.originalname;
    if (req.body.ativo === undefined) ad.ativo = true;
    ad.atualizadoEm = Date.now();
    ads.push(ad);
    return ad;
  });
  saveAds();
  res.json({ ok: true, criados: created.length });
});

// Anúncio só de texto
app.post('/api/anuncios/texto', exigeEnvio, exigeLicenca, (req, res) => {
  const ad = sanitizeFields(req.body, {
    id: crypto.randomUUID(), titulo: '', tipo: 'texto', texto: '',
    corFundo: '#1e3a8a', corTexto: '#ffffff', tamanho: 'M', telas: [],
    inicio: null, fim: null, duracao: 0, ativo: true, criadoEm: Date.now(),
  });
  if (!ad.texto.trim()) return res.status(400).json({ erro: 'Escreva o texto do anúncio.' });
  if (!ad.titulo) ad.titulo = ad.texto.trim().split('\n')[0].slice(0, 60);
  ad.ativo = req.body.ativo === undefined ? true : ad.ativo;
  ad.atualizadoEm = Date.now();
  ads.push(ad);
  saveAds();
  res.json({ ok: true, criados: 1 });
});

app.put('/api/anuncios/:id', exigeAdmin, (req, res) => {
  const ad = ads.find(a => a.id === req.params.id);
  if (!ad) return res.status(404).json({ erro: 'Anúncio não encontrado' });
  sanitizeFields(req.body, ad);
  ad.atualizadoEm = Date.now();
  saveAds();
  res.json(ad);
});

// Reordenar: recebe a lista de ids na nova ordem
app.post('/api/ordem', exigeAdmin, (req, res) => {
  const ids = Array.isArray(req.body.ids) ? req.body.ids : [];
  const pos = new Map(ids.map((id, i) => [id, i]));
  ads.sort((a, b) => (pos.get(a.id) ?? 1e9) - (pos.get(b.id) ?? 1e9));
  saveAds();
  res.json({ ok: true });
});

app.delete('/api/anuncios/:id', exigeAdmin, (req, res) => {
  const i = ads.findIndex(a => a.id === req.params.id);
  if (i < 0) return res.status(404).json({ erro: 'Anúncio não encontrado' });
  const [ad] = ads.splice(i, 1);
  saveAds();
  if (ad.arquivo) fs.unlink(path.join(MEDIA_DIR, path.basename(ad.arquivo)), () => {});
  res.json({ ok: true });
});

// ---------- redes sociais ----------
const social = require('./social')({
  config, saveConfig, MEDIA_DIR,
  hasExternal: id => ads.some(a => a.externalId === id),
  addAd: ad => { ad.telas = []; ads.push(ad); saveAds(); },
});

app.get('/api/social', exigeAdmin, (req, res) => res.json(social.publicState()));
app.put('/api/social', exigeAdmin, (req, res) => { social.update(req.body || {}); res.json(social.publicState()); });
app.post('/api/social/sincronizar', exigeAdmin, async (req, res) => {
  await social.sync();
  res.json(social.publicState());
});

// ---------- previsão do tempo e notícias ----------
const info = require('./info')({ config, saveConfig });

app.get('/api/informativos', exigeAdmin, (req, res) => res.json(info.publicState()));
app.put('/api/informativos', exigeAdmin, async (req, res) => {
  try { await info.update(req.body || {}); res.json(info.publicState()); }
  catch (e) { res.status(400).json({ erro: e.message }); }
});

app.use((err, req, res, next) => {
  console.error(err);
  res.status(500).json({ erro: 'Erro interno' });
});

app.listen(PORT, '0.0.0.0', () => {
  const b = baseUrl();
  console.log('\n=== Painel de Anúncios rodando ===');
  console.log(`Painel:              ${b}/admin   (neste computador: http://localhost:${PORT}/admin)`);
  console.log(`Abra nas TVs:        ${b}/tv`);
  if (!config.senhaHash) console.log('Primeiro acesso: abra o painel e informe a chave de licença e uma senha.');
  console.log('Deixe esta janela aberta enquanto usar o painel.\n');
  licenca.start();
  appTv.start();
  // status das telas para a central de monitoramento do fornecedor (a cada minuto)
  const reportar = () => licenca.reportar({
    janela: config.alertas, fusoMin: new Date().getTimezoneOffset(),
    telas: telas.lista().map(t => ({ id: t.id, nome: t.nome, online: t.online, monitorar: t.monitorar,
      ultimoContato: t.ultimoContato, ip: t.ip, exibindo: tituloExibindo(t.exibindo),
      app: (/PainelAnunciosTV\/([\d.]+)/.exec(t.agente || '') || [])[1] || null })),
  });
  // espera as TVs reconectarem após um reinício, para não acusar offline à toa
  setTimeout(() => { reportar(); setInterval(reportar, (Number(process.env.STATUS_INTERVALO_SEG) || 60) * 1000); },
    ((Number(process.env.TELA_OFFLINE_SEG) || 75) + 5) * 1000);
  social.start();
  info.start();
});
