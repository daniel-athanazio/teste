// Conteúdo informativo intercalado com os anúncios: previsão do tempo e notícias.
// Previsão: Open-Meteo (sem cadastro/chave). Notícias: feeds RSS públicos (G1, Google Notícias etc.).
const GEO_API = process.env.GEO_API || 'https://geocoding-api.open-meteo.com/v1';
const METEO_API = process.env.METEO_API || 'https://api.open-meteo.com/v1';
const MIN = 60 * 1000;

const FEEDS_SUGERIDOS = [
  { nome: 'G1 — Últimas notícias', url: 'https://g1.globo.com/rss/g1/' },
  { nome: 'G1 — Economia', url: 'https://g1.globo.com/rss/g1/economia/' },
  { nome: 'ge — Esportes', url: 'https://ge.globo.com/rss/ge/' },
  { nome: 'Google Notícias — Brasil', url: 'https://news.google.com/rss?hl=pt-BR&gl=BR&ceid=BR:pt-419' },
];

// Códigos de tempo da OMM → descrição e ícone
function condicao(code) {
  if (code === 0) return ['Céu limpo', 'sol'];
  if (code <= 2) return ['Parcialmente nublado', 'solnuvem'];
  if (code === 3) return ['Nublado', 'nuvem'];
  if (code <= 48) return ['Neblina', 'nuvem'];
  if (code <= 57) return ['Garoa', 'chuva'];
  if (code <= 67) return ['Chuva', 'chuva'];
  if (code <= 77) return ['Neve', 'neve'];
  if (code <= 82) return ['Pancadas de chuva', 'chuva'];
  if (code <= 86) return ['Neve', 'neve'];
  return ['Tempestade', 'raio'];
}

// ----- RSS minimalista (sem dependências) -----
function decode(s) {
  return String(s || '')
    .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')
    .replace(/&#x([0-9a-f]+);/gi, (m, h) => String.fromCodePoint(parseInt(h, 16)))
    .replace(/&#(\d+);/g, (m, d) => String.fromCodePoint(Number(d)))
    .replace(/&quot;/g, '"').replace(/&apos;|&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&');
}
const tiraTags = s => s.replace(/<[^>]*>/g, ' ');
const semHtml = s => decode(tiraTags(decode(tiraTags(decode(s))))).replace(/\s+/g, ' ').trim();
const tag = (xml, nome) => { const m = xml.match(new RegExp(`<${nome}[^>]*>([\\s\\S]*?)</${nome}>`, 'i')); return m ? m[1] : ''; };
const attr = (xml, re) => { const m = xml.match(re); return m ? decode(m[1]) : ''; };

function parseRss(xml) {
  const fonte = semHtml(tag(tag(xml, 'channel') || xml, 'title'));
  const itens = xml.match(/<item[\s>][\s\S]*?<\/item>/gi) || xml.match(/<entry[\s>][\s\S]*?<\/entry>/gi) || [];
  return itens.map(it => {
    const desc = tag(it, 'description') || tag(it, 'summary') || tag(it, 'content');
    let titulo = semHtml(tag(it, 'title'));
    let origem = fonte;
    const src = semHtml(tag(it, 'source'));
    if (src) { origem = src; titulo = titulo.replace(new RegExp('\\s+-\\s+' + src.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '$'), ''); }
    const imagem =
      attr(it, /<media:content[^>]*url=["']([^"']+)["'][^>]*>/i) ||
      attr(it, /<media:thumbnail[^>]*url=["']([^"']+)["']/i) ||
      attr(it, /<enclosure[^>]*url=["']([^"']+\.(?:jpe?g|png|webp)[^"']*)["']/i) ||
      attr(decode(desc), /<img[^>]*src=["']([^"']+)["']/i);
    const data = Date.parse(semHtml(tag(it, 'pubDate') || tag(it, 'published') || tag(it, 'updated'))) || 0;
    let resumo = semHtml(tag(it, 'atom:subtitle')) || semHtml(desc);
    if (resumo.startsWith(titulo.slice(0, 40))) resumo = ''; // Google Notícias repete o título
    if (resumo.length > 260) resumo = resumo.slice(0, 257).replace(/\s+\S*$/, '') + '…';
    return {
      titulo,
      resumo,
      imagem: /^https?:\/\//.test(imagem) ? imagem : '',
      fonte: origem,
      data,
    };
  }).filter(n => n.titulo && !/^(AO VIVO|VÍDEOS?|Assista)\b/i.test(n.titulo));
}

module.exports = function createInfo({ config, saveConfig }) {
  const defaults = {
    aCada: 2,          // mostra 1 tela informativa a cada N anúncios
    duracao: 12,       // segundos de cada tela informativa
    clima: { ativo: false, cidade: '', nome: '', lat: null, lon: null },
    noticias: { ativo: false, feeds: [FEEDS_SUGERIDOS[0].url], quantidade: 10 },
  };
  config.info = Object.assign({}, defaults, config.info);
  config.info.clima = Object.assign({}, defaults.clima, config.info.clima);
  config.info.noticias = Object.assign({}, defaults.noticias, config.info.noticias);
  const cfg = () => config.info;

  const cache = { clima: null, noticias: [], erros: {}, atualizadoClima: null, atualizadoNoticias: null };

  async function getJson(url) {
    const r = await fetch(url);
    const j = await r.json().catch(() => ({}));
    if (!r.ok || j.error) throw new Error(j.reason || `HTTP ${r.status}`);
    return j;
  }

  async function buscarCidade(nome) {
    const j = await getJson(`${GEO_API}/search?name=${encodeURIComponent(nome)}&count=1&language=pt`);
    const c = j.results && j.results[0];
    if (!c) throw new Error(`Cidade "${nome}" não encontrada`);
    const uf = c.admin1 && c.country_code === 'BR' ? siglaUf(c.admin1) : c.country;
    return { lat: c.latitude, lon: c.longitude, nome: c.name + (uf ? ', ' + uf : '') };
  }

  async function atualizarClima() {
    const c = cfg().clima;
    if (!c.ativo || c.lat == null) { cache.clima = null; return; }
    try {
      const j = await getJson(`${METEO_API}/forecast?latitude=${c.lat}&longitude=${c.lon}` +
        '&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code' +
        '&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=4');
      const [desc, icone] = condicao(j.current.weather_code);
      cache.clima = {
        cidade: c.nome,
        temp: Math.round(j.current.temperature_2m),
        sensacao: Math.round(j.current.apparent_temperature),
        umidade: Math.round(j.current.relative_humidity_2m),
        vento: Math.round(j.current.wind_speed_10m),
        desc, icone,
        dias: j.daily.time.map((d, i) => {
          const [dd, ic] = condicao(j.daily.weather_code[i]);
          return { data: d, max: Math.round(j.daily.temperature_2m_max[i]), min: Math.round(j.daily.temperature_2m_min[i]),
                   chuva: j.daily.precipitation_probability_max[i], desc: dd, icone: ic };
        }),
      };
      cache.atualizadoClima = Date.now();
      delete cache.erros.clima;
    } catch (e) {
      cache.erros.clima = e.message; console.error('[clima]', e.message);
    }
  }

  async function atualizarNoticias() {
    const n = cfg().noticias;
    if (!n.ativo || !n.feeds.length) { cache.noticias = []; return; }
    const todas = [], erros = [];
    await Promise.all(n.feeds.map(async url => {
      try {
        const r = await fetch(url, { headers: { 'User-Agent': 'Mozilla/5.0 (PainelAnuncios)' } });
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        todas.push(...parseRss(await r.text()).slice(0, n.quantidade));
      } catch (e) { erros.push(`${url}: ${e.message}`); }
    }));
    if (todas.length || !erros.length) {
      const vistos = new Set();
      cache.noticias = todas.sort((a, b) => b.data - a.data)
        .filter(x => !vistos.has(x.titulo) && vistos.add(x.titulo))
        .slice(0, n.quantidade);
      cache.atualizadoNoticias = Date.now();
    }
    if (erros.length) { cache.erros.noticias = erros.join(' · '); console.error('[notícias]', cache.erros.noticias); }
    else delete cache.erros.noticias;
  }

  // Dados enviados para a TV
  function paraTv() {
    const c = cfg();
    return {
      aCada: c.aCada, duracao: c.duracao,
      clima: c.clima.ativo ? cache.clima : null,
      noticias: c.noticias.ativo ? cache.noticias : [],
    };
  }

  function publicState() {
    return { ...cfg(), feedsSugeridos: FEEDS_SUGERIDOS, erros: cache.erros,
      atualizadoClima: cache.atualizadoClima, atualizadoNoticias: cache.atualizadoNoticias,
      totalNoticias: cache.noticias.length, climaAgora: cache.clima };
  }

  async function update(b) {
    const c = cfg();
    const num = (v, min, max, def) => { const n = Number(v); return Number.isFinite(n) ? Math.max(min, Math.min(max, Math.round(n))) : def; };
    if (b.aCada !== undefined) c.aCada = num(b.aCada, 0, 50, 2);
    if (b.duracao !== undefined) c.duracao = num(b.duracao, 4, 120, 12);
    if (b.clima) {
      if (b.clima.ativo !== undefined) c.clima.ativo = !!b.clima.ativo;
      const cidade = b.clima.cidade !== undefined ? String(b.clima.cidade).trim() : c.clima.cidade;
      if (cidade && (cidade !== c.clima.cidade || c.clima.lat == null)) {
        Object.assign(c.clima, await buscarCidade(cidade), { cidade }); // lança erro se não achar
      }
    }
    if (b.noticias) {
      if (b.noticias.ativo !== undefined) c.noticias.ativo = !!b.noticias.ativo;
      if (Array.isArray(b.noticias.feeds)) {
        c.noticias.feeds = b.noticias.feeds.map(s => String(s).trim()).filter(s => /^https?:\/\//.test(s)).slice(0, 10);
      }
      if (b.noticias.quantidade !== undefined) c.noticias.quantidade = num(b.noticias.quantidade, 1, 30, 10);
    }
    saveConfig();
    await Promise.all([atualizarClima(), atualizarNoticias()]);
  }

  function start() {
    atualizarClima(); atualizarNoticias();
    setInterval(atualizarClima, 30 * MIN);
    setInterval(atualizarNoticias, 15 * MIN);
  }

  return { paraTv, publicState, update, start };
};

const UFS = { 'Acre': 'AC', 'Alagoas': 'AL', 'Amapá': 'AP', 'Amazonas': 'AM', 'Bahia': 'BA', 'Ceará': 'CE', 'Distrito Federal': 'DF',
  'Espírito Santo': 'ES', 'Goiás': 'GO', 'Maranhão': 'MA', 'Mato Grosso': 'MT', 'Mato Grosso do Sul': 'MS', 'Minas Gerais': 'MG',
  'Pará': 'PA', 'Paraíba': 'PB', 'Paraná': 'PR', 'Pernambuco': 'PE', 'Piauí': 'PI', 'Rio de Janeiro': 'RJ', 'Rio Grande do Norte': 'RN',
  'Rio Grande do Sul': 'RS', 'Rondônia': 'RO', 'Roraima': 'RR', 'Santa Catarina': 'SC', 'São Paulo': 'SP', 'Sergipe': 'SE', 'Tocantins': 'TO' };
const siglaUf = nome => UFS[nome] || nome;
module.exports.parseRss = parseRss;
