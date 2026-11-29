// Registros do ponto conforme a Portaria MTP 671/2021 (REP-P):
// - arquivo só de inclusão (append-only): nada é alterado nem apagado
// - NSR (número sequencial de registro) único e crescente
// - cada marcação tem um código hash SHA-256 encadeado ao da marcação anterior
// - AFD (Arquivo Fonte de Dados) gerado no leiaute do Anexo V (versão 003)
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const TZ = process.env.TZ_PONTO || 'America/Sao_Paulo';
const sha256 = s => crypto.createHash('sha256').update(s).digest('hex');

// Data/hora no fuso do estabelecimento
function partes(date = new Date()) {
  const f = new Intl.DateTimeFormat('en-CA', {
    timeZone: TZ, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23', timeZoneName: 'longOffset',
  });
  const p = Object.fromEntries(f.formatToParts(date).map(x => [x.type, x.value]));
  const off = (p.timeZoneName.replace('GMT', '') || '+00:00').replace(':', '');
  return { data: `${p.year}-${p.month}-${p.day}`, hora: `${p.hour}:${p.minute}`, seg: p.second, off };
}
// Formato do AFD: AAAA-MM-ddThh:mm:ssZZZZZ (24 caracteres)
const dataHoraAfd = (d, comSegundos) => { const p = partes(d); return `${p.data}T${p.hora}:${comSegundos ? p.seg : '00'}${p.off}`; };

// Campos do AFD: numéricos à direita com zeros; alfanuméricos à esquerda com espaços
const num = (v, n) => String(v ?? '').replace(/\D/g, '').slice(-n).padStart(n, '0');
const alfa = (v, n) => String(v ?? '').replace(/[^\x20-\x7E\xA0-\xFF]/g, '').slice(0, n).padEnd(n, ' ');

function criar({ DATA_DIR }) {
  const ARQ = path.join(DATA_DIR, 'registros.jsonl');
  const ARQ_AJ = path.join(DATA_DIR, 'ajustes.jsonl');
  const lerLinhas = f => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l)); } catch { return []; } };
  const anexar = (f, obj) => {
    const fd = fs.openSync(f, 'a');
    try { fs.writeSync(fd, JSON.stringify(obj) + '\n'); fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
  };

  const registros = lerLinhas(ARQ);
  const ajustes = lerLinhas(ARQ_AJ);
  const proximoNsr = () => (registros.length ? registros[registros.length - 1].nsr : 0) + 1;
  const ultimoHash = () => { for (let i = registros.length - 1; i >= 0; i--) if (registros[i].tipo === 7) return registros[i].hash; return ''; };

  // Campos 1 a 7 do registro tipo 7 (marcação de ponto do REP-P)
  const campos7 = r => num(r.nsr, 9) + '7' + r.dataHora + num(r.cpf, 12) + r.gravacao + r.coletor + r.online;

  function marcar({ colaborador, metodo, distancia, agora = new Date() }) {
    const r = {
      nsr: proximoNsr(), tipo: 7,
      dataHora: dataHoraAfd(agora, false),
      gravacao: dataHoraAfd(new Date(), true),
      cpf: colaborador.cpf, colaboradorId: colaborador.id, nome: colaborador.nome,
      coletor: '02',   // 02 = navegador de internet
      online: '0',     // 0 = marcação on-line
      metodo,          // 'face' ou 'pin' (informação interna, não vai no AFD)
      distancia: distancia != null ? Number(distancia.toFixed(4)) : undefined,
      ts: agora.getTime(),
    };
    r.hash = sha256(campos7(r) + ultimoHash());
    anexar(ARQ, r);
    registros.push(r);
    return r;
  }

  // Registro tipo 5: inclusão (I), alteração (A) ou exclusão (E) de empregado
  function eventoEmpregado({ operacao, colaborador, cpfResponsavel }) {
    const r = {
      nsr: proximoNsr(), tipo: 5, gravacao: dataHoraAfd(new Date(), true), operacao,
      cpf: colaborador.cpf, nome: colaborador.nome, colaboradorId: colaborador.id, cpfResponsavel, ts: Date.now(),
    };
    anexar(ARQ, r);
    registros.push(r);
    return r;
  }

  // Confere NSR sequencial e a cadeia de hashes
  function integridade() {
    let ant = '', esperado = 1;
    for (const r of registros) {
      if (r.nsr !== esperado) return { ok: false, erro: `NSR fora de sequência no registro ${r.nsr} (esperado ${esperado})` };
      esperado++;
      if (r.tipo !== 7) continue;
      if (sha256(campos7(r) + ant) !== r.hash) return { ok: false, erro: `Hash não confere na marcação NSR ${r.nsr}` };
      ant = r.hash;
    }
    return { ok: true, total: registros.length, marcacoes: registros.filter(r => r.tipo === 7).length };
  }

  function afd({ empresa, de, ate }) {
    const noPeriodo = r => { const d = (r.dataHora || r.gravacao).slice(0, 10); return (!de || d >= de) && (!ate || d <= ate); };
    const lista = registros.filter(noPeriodo);
    const datas = lista.map(r => (r.dataHora || r.gravacao).slice(0, 10)).sort();
    const linhas = [];
    linhas.push(
      '000000000' + '1' + (empresa.tipoId === 'cpf' ? '2' : '1') + num(empresa.documento, 14) + alfa(empresa.cno, 14) +
      alfa(empresa.razaoSocial, 150) + alfa(empresa.registroInpi, 17) + (de || datas[0] || partes().data) +
      (ate || datas[datas.length - 1] || partes().data) + dataHoraAfd(new Date(), true) + '003' +
      (empresa.desenvolvedorTipoId === 'cpf' ? '2' : '1') + num(empresa.desenvolvedorDocumento, 14) + alfa('', 30) + alfa('', 4)
    );
    const cont = { 2: 0, 3: 0, 4: 0, 5: 0, 6: 0, 7: 0 };
    for (const r of lista) {
      cont[r.tipo]++;
      if (r.tipo === 7) linhas.push(campos7(r) + r.hash);
      else if (r.tipo === 5) linhas.push(num(r.nsr, 9) + '5' + r.gravacao + r.operacao + num(r.cpf, 12) + alfa(r.nome, 52) + alfa('', 4) + num(r.cpfResponsavel, 11));
    }
    linhas.push('999999999' + [2, 3, 4, 5, 6, 7].map(t => num(cont[t], 9)).join('') + '9');
    return Buffer.from(linhas.join('\r\n') + '\r\n', 'latin1');
  }

  // Ajustes (tratamento de ponto): ficam em arquivo separado; a marcação original nunca muda
  function ajustar(a) {
    const reg = { id: crypto.randomBytes(6).toString('hex'), criadoEm: new Date().toISOString(), ...a };
    anexar(ARQ_AJ, reg);
    ajustes.push(reg);
    return reg;
  }

  // Marcações que valem para o cálculo, já com ajustes aplicados
  function efetivas(colaboradorId, de, ate) {
    const desconsideradas = new Map(ajustes.filter(a => a.tipo === 'desconsiderar').map(a => [a.nsr, a]));
    const out = [];
    for (const r of registros) {
      if (r.tipo !== 7 || r.colaboradorId !== colaboradorId) continue;
      const data = r.dataHora.slice(0, 10);
      if (data < de || data > ate) continue;
      const d = desconsideradas.get(r.nsr);
      out.push({ data, hora: r.dataHora.slice(11, 16), origem: 'R', nsr: r.nsr, metodo: r.metodo, desconsiderada: !!d, motivo: d?.motivo });
    }
    for (const a of ajustes) {
      if (a.tipo !== 'inclusao' || a.colaboradorId !== colaboradorId || a.data < de || a.data > ate) continue;
      out.push({ data: a.data, hora: a.hora, origem: 'I', motivo: a.motivo, ajusteId: a.id });
    }
    return out.sort((x, y) => (x.data + x.hora).localeCompare(y.data + y.hora));
  }

  return { registros, ajustes, marcar, eventoEmpregado, integridade, afd, ajustar, efetivas };
}

module.exports = { criar, partes, TZ };
