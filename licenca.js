// Licença do Painel de Anúncios: ativação online, renovação periódica e verificação da assinatura.
// O arquivo licenca-config.json (fornecido pelo servidor de licenças) traz o endereço do servidor
// e a chave pública usada para conferir as licenças. Sem ele o app não pode ser ativado.
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');

const RENOVAR_A_CADA = 6 * 3600 * 1000;
const VERSAO = require('./package.json').version;

module.exports = function createLicenca({ DATA_DIR }) {
  const ARQ = path.join(DATA_DIR, 'licenca.json');
  const CONFIG_ARQ = process.env.LICENCA_CONFIG || path.join(__dirname, 'licenca-config.json');

  let cfgServidor = null, chavePublica = null, erroConfig = null;
  try {
    const c = JSON.parse(fs.readFileSync(CONFIG_ARQ, 'utf8'));
    cfgServidor = (process.env.LICENCA_SERVIDOR || c.servidor || '').replace(/\/$/, '');
    chavePublica = crypto.createPublicKey(c.chavePublica);
  } catch {
    erroConfig = 'Arquivo licenca-config.json não encontrado ou inválido. Ele é fornecido junto com o sistema.';
  }

  let est = {};
  try { est = JSON.parse(fs.readFileSync(ARQ, 'utf8')); } catch {}
  if (!est.instalacao) est.instalacao = crypto.randomUUID();
  const salvar = () => { fs.writeFileSync(ARQ + '.tmp', JSON.stringify(est, null, 2)); fs.renameSync(ARQ + '.tmp', ARQ); };
  salvar();

  // Confere assinatura e validade da licença guardada
  function verificar() {
    if (erroConfig) return { valida: false, motivo: erroConfig };
    if (!est.licenca) return { valida: false, motivo: est.motivo || 'Licença não ativada.' };
    let dados;
    try {
      const buf = Buffer.from(est.licenca, 'base64');
      if (!crypto.verify(null, buf, chavePublica, Buffer.from(est.assinatura, 'base64'))) throw new Error();
      dados = JSON.parse(buf.toString('utf8'));
    } catch {
      return { valida: false, motivo: 'Licença com assinatura inválida.' };
    }
    const agora = Date.now();
    if (dados.instalacao !== est.instalacao || dados.chave !== est.chave) return { valida: false, motivo: 'Licença emitida para outra instalação.' };
    // relógio atrasado de propósito? (mais de 1h antes do maior horário já visto)
    if (est.maiorHorario && agora < est.maiorHorario - 3600 * 1000) return { valida: false, motivo: 'O relógio do computador está atrasado. Corrija a data e a hora.', dados };
    if (agora > dados.validoAte) return { valida: false, motivo: 'Licença vencida. Contate o fornecedor para renovar.', dados };
    if (agora > dados.renovarAte) return { valida: false, motivo: 'Não foi possível renovar a licença (sem conexão com o servidor de licenças há vários dias).', dados };
    return { valida: true, dados };
  }

  async function chamar(rota, chave) {
    const r = await fetch(`${cfgServidor}/api/v1/${rota}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ chave, instalacao: est.instalacao, nome: os.hostname(), versao: VERSAO }),
      signal: AbortSignal.timeout(20000),
    });
    const j = await r.json().catch(() => ({}));
    return { ok: r.ok, status: r.status, j };
  }

  function guardar(chave, j) {
    est.chave = j && j.licenca ? JSON.parse(Buffer.from(j.licenca, 'base64')).chave : chave;
    est.licenca = j.licenca; est.assinatura = j.assinatura;
    est.ultimaRenovacao = Date.now(); est.ultimoErro = null; est.motivo = null;
  }

  // Ativa uma chave nova (primeira configuração ou troca de chave)
  async function ativar(chave) {
    if (erroConfig) throw new Error(erroConfig);
    chave = String(chave || '').trim().toUpperCase();
    if (!chave) throw new Error('Informe a chave de licença.');
    let r;
    try { r = await chamar('ativar', chave); }
    catch { throw new Error('Não foi possível falar com o servidor de licenças. Verifique a internet.'); }
    if (!r.ok) throw new Error(r.j.erro || `Erro ${r.status} no servidor de licenças`);
    const anterior = { ...est };
    guardar(chave, r.j);
    const v = verificar();
    if (!v.valida) { est = anterior; salvar(); throw new Error(v.motivo); }
    salvar();
    return estado();
  }

  // Renovação periódica
  async function renovar() {
    if (erroConfig || !est.chave) return estado();
    try {
      const r = await chamar('renovar', est.chave);
      if (r.ok) guardar(est.chave, r.j);
      else if (r.j.revogada) { est.licenca = null; est.assinatura = null; est.motivo = r.j.erro; est.ultimoErro = r.j.erro; }
      else est.ultimoErro = r.j.erro || `Erro ${r.status}`;
    } catch (e) {
      est.ultimoErro = 'Sem conexão com o servidor de licenças';
    }
    salvar();
    return estado();
  }

  function estado() {
    const v = verificar();
    const d = v.dados || {};
    const avisos = [];
    if (v.valida) {
      const diasVence = Math.ceil((d.validoAte - Date.now()) / 864e5);
      if (diasVence <= 7) avisos.push(`A licença vence em ${diasVence} dia(s).`);
      const diasCarencia = Math.ceil((d.renovarAte - Date.now()) / 864e5);
      if (est.ultimoErro && diasCarencia <= 5) avisos.push(`Sem renovar a licença: o sistema para em ${diasCarencia} dia(s) se não voltar a conexão.`);
    }
    return {
      valida: v.valida, motivo: v.motivo || null,
      cliente: d.cliente || null, maxTelas: d.maxTelas || 0,
      validoAte: d.validoAte || null, renovarAte: d.renovarAte || null,
      chave: est.chave ? est.chave.replace(/^(.{3}).*(.{4})$/, '$1••••-••••-••••-$2') : null,
      ultimaRenovacao: est.ultimaRenovacao || null, ultimoErro: est.ultimoErro || null,
      servidor: cfgServidor, semConfig: !!erroConfig, avisos,
    };
  }

  // Envia ao servidor do fornecedor o status das telas (central de monitoramento)
  async function reportar(dados) {
    if (erroConfig || !est.chave || !est.licenca) return;
    try {
      await fetch(`${cfgServidor}/api/v1/status`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ chave: est.chave, instalacao: est.instalacao, versao: VERSAO, ...dados }),
        signal: AbortSignal.timeout(15000),
      });
    } catch { /* sem internet: o servidor do fornecedor vai acusar "sistema sem comunicação" */ }
  }

  function start() {
    renovar();
    setInterval(renovar, RENOVAR_A_CADA);
    // registra o maior horário visto (detecta relógio voltado para trás)
    const marcar = () => { if (Date.now() > (est.maiorHorario || 0)) { est.maiorHorario = Date.now(); salvar(); } };
    marcar(); setInterval(marcar, 10 * 60 * 1000);
  }

  // dados para falar com o servidor do fornecedor (só com licença válida)
  function credenciais() {
    if (erroConfig || !est.chave || !verificar().valida) return null;
    return { servidor: cfgServidor, chave: est.chave, instalacao: est.instalacao };
  }

  return { ativar, renovar, estado, reportar, credenciais, valida: () => verificar().valida, maxTelas: () => (verificar().dados || {}).maxTelas || 0, start };
};
