// Prueba en PC de "Órdenes por voz" conectada a Action Sales.
// Abre http://localhost:8099. El navegador no puede hablar directo con Action Sales, así que este programa
// hace de intermediario: inicia sesión con tu mail y clave (igual que la web) y crea la O/S con tu usuario.
// La clave queda solo en la memoria de este programa mientras está abierto; en disco se guarda solo el token (vence en ~24 h).
const http = require('http'), fs = require('fs'), path = require('path');

const AUTH = process.env.AS_AUTH || 'https://auth.actionsales.com.ar/?app=crm';
const API = process.env.AS_API || 'https://api.actionsales.com.ar/api/v2';
const ARCHIVO_TOKEN = path.join(__dirname, 'sesion.json');
// Área: la del usuario que inicia sesión. Tarea: "Soporte IT" si el área la tiene (Técnica), si no "Consultoría", si no ninguna.
const TAREAS_PREFERIDAS = [/soporte it/i, /^consultor[ií]a$/i, /consultor/i];
const MODOS = { remoto: 2, presencial: 1 };

let sesion = null;                       // { token, mail, idUsuario, vence }
try { sesion = JSON.parse(fs.readFileSync(ARCHIVO_TOKEN, 'utf8')); } catch {}

// ---------- Login (mismo camino que la web) ----------
async function login(mail, clave) {
  const jar = new Map();                 // host -> Map(nombre -> valor)
  const guardarCookies = (url, res) => {
    const host = new URL(url).host;
    for (const c of res.headers.getSetCookie?.() || []) {
      const [par, ...attrs] = c.split(';');
      const i = par.indexOf('='); const n = par.slice(0, i).trim(), v = par.slice(i + 1).trim();
      const dom = (attrs.find(a => /^\s*domain=/i.test(a)) || '').split('=')[1]?.trim().replace(/^\./, '') || host;
      if (!jar.has(dom)) jar.set(dom, new Map());
      jar.get(dom).set(n, v);
    }
  };
  const cookiesPara = url => {
    const host = new URL(url).host; const res = [];
    for (const [dom, m] of jar) if (host === dom || host.endsWith('.' + dom)) for (const [n, v] of m) res.push(`${n}=${v}`);
    return res.join('; ');
  };
  async function pedir(url, opts = {}) {
    // sigue redirecciones a mano para no perder cookies entre dominios
    for (let i = 0; i < 10; i++) {
      const res = await fetch(url, { ...opts, redirect: 'manual', headers: { ...(opts.headers || {}), Cookie: cookiesPara(url), 'User-Agent': 'Mozilla/5.0 OrdenesPorVoz' } });
      guardarCookies(url, res);
      const loc = res.headers.get('location');
      if (res.status >= 300 && res.status < 400 && loc) { url = new URL(loc, url).toString(); opts = {}; continue; }
      return { url, res, texto: await res.text() };
    }
    throw new Error('Demasiadas redirecciones en el login');
  }

  const inicio = await pedir(AUTH);
  const af = /name="__RequestVerificationToken"[^>]*value="([^"]+)"/.exec(inicio.texto) || /value="([^"]+)"[^>]*name="__RequestVerificationToken"/.exec(inicio.texto);
  if (!af) throw new Error('No encontré el formulario de login de Action Sales');
  const cuerpo = new URLSearchParams({ Mail: mail, Clave: clave, __RequestVerificationToken: af[1] });
  let fin = await pedir(AUTH, { method: 'POST', body: cuerpo, headers: { 'Content-Type': 'application/x-www-form-urlencoded' } });

  const paginasDePaso = [];
  const buscarToken = () => { for (const m of jar.values()) if (m.get('AccessToken')) return decodeURIComponent(m.get('AccessToken')); return null; };
  let token = buscarToken();
  // Páginas "de paso" (ej. /Entrar): navegan con JavaScript o con un formulario que se envía solo. Se siguen hasta 5 veces.
  for (let i = 0; !token && i < 5; i++) {
    const sig = siguientePaso(fin.texto, fin.url);
    if (!sig) break;
    console.log('Página de paso:', fin.url.split('?')[0], '->', sig.url.split('?')[0], sig.form ? `(formulario: ${[...sig.form.keys()].join(', ')})` : '');
    paginasDePaso.push(`<!-- ${fin.url} -->\n${fin.texto}`);
    fin = sig.form ? await pedir(sig.url, { method: 'POST', body: sig.form, headers: { 'Content-Type': 'application/x-www-form-urlencoded' } }) : await pedir(sig.url);
    token = buscarToken();
  }
  if (!token) {
    const error = (/class="[^"]*(?:error|validation|alert)[^"]*"[^>]*>([^<]{3,200})</i.exec(fin.texto) || [])[1];
    console.log('Login sin token. Terminó en:', fin.url, 'HTTP', fin.res.status);
    console.log('Cookies recibidas:', [...jar].map(([d, m]) => d + ': ' + [...m.keys()].join(',')).join(' | '));
    // copia de la última página para revisar, con los valores largos tapados
    const tapado = [...paginasDePaso, `<!-- ${fin.url} -->\n${fin.texto}`].join('\n\n<!-- ======== -->\n\n').replace(/[A-Za-z0-9_\-+\/=]{40,}/g, '<LARGO>');
    fs.writeFileSync(path.join(__dirname, 'login-debug.html'), tapado);
    throw new Error(error ? entidades(error.trim()) : 'Usuario o clave incorrectos (o Action Sales pidió un paso extra: mirá la ventana negra)');
  }
  const claims = JSON.parse(Buffer.from(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString());
  sesion = { token, mail, idUsuario: String(claims.IdCRMEmpresa ?? ''), vence: (claims.exp || 0) * 1000 };
  fs.writeFileSync(ARCHIVO_TOKEN, JSON.stringify(sesion));
  console.log(`Sesión iniciada como ${mail} (usuario ${sesion.idUsuario})`);
}

/** Busca a dónde navega una página de paso: formulario autoenviado, location.href/replace/assign o meta refresh. */
const entidades = t => t.replace(/&#x([0-9a-f]+);/gi, (_, h) => String.fromCodePoint(parseInt(h, 16))).replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(+d))
  .replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
function siguientePaso(html, base) {
  const dec = u => entidades(u).replace(/\\\//g, '/');
  const form = /<form[^>]*action=["']([^"']+)["'][^>]*>([\s\S]*?)<\/form>/i.exec(html);
  if (form && /submit\(\)/.test(html)) {
    const datos = new URLSearchParams();
    for (const m of form[2].matchAll(/<input[^>]*>/gi)) {
      const n = /name=["']([^"']+)["']/i.exec(m[0]), v = /value=["']([^"']*)["']/i.exec(m[0]);
      if (n) datos.append(entidades(n[1]), v ? entidades(v[1]) : '');
    }
    return { url: new URL(dec(form[1]), base).toString(), form: datos };
  }
  const js = /location(?:\.href)?\s*=\s*["'`]([^"'`]+)["'`]|location\.(?:replace|assign)\(\s*["'`]([^"'`]+)["'`]/.exec(html);
  if (js) return { url: new URL(dec(js[1] || js[2]), base).toString() };
  const meta = /http-equiv=["']refresh["'][^>]*url=([^"'>]+)/i.exec(html);
  if (meta) return { url: new URL(dec(meta[1]), base).toString() };
  return null;
}

// ---------- API interna de Action Sales ----------
async function api(ruta, opts = {}) {
  if (!sesion || Date.now() > sesion.vence - 60000) throw Object.assign(new Error('La sesión venció, ingresá de nuevo'), { status: 401 });
  const r = await fetch(API + ruta, { ...opts, headers: { 'Content-Type': 'application/json; charset=utf-8', Authorization: 'Bearer ' + sesion.token, ...(opts.headers || {}) } });
  const t = await r.text();
  if (r.status === 401) { sesion = null; throw Object.assign(new Error('La sesión venció, ingresá de nuevo'), { status: 401 }); }
  if (!r.ok) throw new Error(`Action Sales respondió ${r.status}: ${t.slice(0, 200)}`);
  return t ? JSON.parse(t) : null;
}
const norm = s => String(s || '').toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/[^a-z0-9 ]/g, ' ').replace(/\s+/g, ' ').trim();

async function buscarClientes(q) {
  const qs = new URLSearchParams({ prefixText: q, resultadosCliente: '2000', ClientesPropios: 'False', Vendedor: '-1', Sincronizado: 'false', incluyeClientesPotenciales: 'true', GeneraPresupuestoInhabilitado: 'false' });
  const lista = await api('/Clientes/Buscador?' + qs);
  const palabras = norm(q).split(' ').filter(Boolean);
  const unicos = new Map();
  for (const c of lista || []) {
    const n = norm(c.NombreCliente);
    if (palabras.every(p => n.includes(p)) && !unicos.has(c.ID)) unicos.set(c.ID, { id: c.ID, codigo: String(c.CodigoCliente || '').trim(), nombre: String(c.NombreCliente || '').trim() });
  }
  // primero los que empiezan con lo dicho, después los más cortos
  return [...unicos.values()].sort((a, b) => (norm(b.nombre).startsWith(norm(q)) - norm(a.nombre).startsWith(norm(q))) || a.nombre.length - b.nombre.length);
}

async function contactos(idCliente) {
  const l = await api(`/Contactos?IdCliente=${encodeURIComponent(idCliente)}&IdSucursal=-1`);
  return (l || []).map(c => ({ id: c.ID, nombre: String(c.NombreCompleto || `${c.Nombre || ''} ${c.Apellido || ''}`).trim() })).filter(c => c.nombre);
}

/** Área del usuario logueado (de /Usuarios) con su nombre y si usa materiales (de /Areas). */
async function areaUsuario() {
  if (sesion.area) return sesion.area;
  const usuarios = await api('/Usuarios');
  const u = (usuarios || []).find(x => String(x.ID) === String(sesion.idUsuario));
  if (!u) throw new Error('No encontré tu usuario en Action Sales para saber tu área');
  const a = (await api('/Areas') || []).find(x => String(x.Id) === String(u.IdArea)) || { Id: u.IdArea, Nombre: `área ${u.IdArea}`, UsaMateriales: false };
  sesion.area = { id: +a.Id, nombre: a.Nombre, usaMateriales: !!a.UsaMateriales };
  fs.writeFileSync(ARCHIVO_TOKEN, JSON.stringify(sesion));
  return sesion.area;
}

async function tareaPara(idArea) {
  const tareas = await api(`/TiposTareaOS?idArea=${idArea}`) || [];
  for (const re of TAREAS_PREFERIDAS) { const t = tareas.find(x => re.test(String(x.Nombre).trim())); if (t) return { id: t.ID, nombre: t.Nombre }; }
  return { id: -1, nombre: null };
}

async function buscarArticulos(q) {
  const qs = new URLSearchParams({ prefixText: q, pantalla: 'MaterialesDesdeOrdenes', filtraBases: 'false', cantidadResultados: '30' });
  const l = await api('/Articulos/GetBuscadorTodos?' + qs);
  const unicos = new Map();
  for (const a of l || []) if (a.Habilitado !== 0 && !unicos.has(a.CodigoArticulo)) unicos.set(a.CodigoArticulo, { codigo: String(a.CodigoArticulo).trim(), descripcion: String(a.Descripcion || a.Articulo || '').trim() });
  return [...unicos.values()];
}

async function crearOS({ idCliente, idContacto, modo, motivo, fecha, inicio, fin, materiales = [] }) {
  const area = await areaUsuario();
  const tarea = await tareaPara(area.id);
  const hoy = new Date().toLocaleDateString('sv-SE', { timeZone: 'America/Argentina/Buenos_Aires' });
  const orden = {
    ID: 0, Fecha: fecha, IdCliente: +idCliente, IdUsuario: sesion.idUsuario, IdArea: String(area.id), FechaGrabado: hoy,
    IdSucursal: -1, IdContacto: idContacto == null ? -1 : +idContacto, IdTipo: '2', IdModo: String(MODOS[modo] ?? 2), IdProyecto: -1,
    IdTicketGenerado: -1, Hilo: 0, Contador: 0, Motivo: motivo, Paquete: false, Cerrada: true, Pendiente: 'NO',
    CampoAdicional: ['-1', '0', '0', '', '', '', '', '', '', ''],
    LstDetallesHoras: [{ ID: 0, Index: 0, IdOrden: 0, Renglon: 1, HoraInicio: inicio, HoraFin: fin, IdProyecto: -1, IdTarea: tarea.id, Tarea: tarea.nombre, Descripcion: motivo, SinCargo: false }],
    LstDetallesMateriales: materiales.map((m, i) => ({ ID: 0, Index: i, IdOrden: 0, CodigoArticulo: m.codigo, Descripcion: m.descripcion, Cantidad: +m.cantidad })),
    LstDetallesTickets: [], Ticket: null, OrdenSerie: [], Adjuntos: [],
  };
  const r = await api('/OS/GuardarOSCRM', { method: 'POST', body: JSON.stringify(orden) });
  if (!r || !r.valido) throw new Error((r && r.mensaje) || 'Action Sales no guardó la orden');
  let numero = r.IdOrden;
  try { numero = (await api(`/OS/${r.IdOrden}`)).Numero || numero; } catch {}
  console.log(`O/S ${numero} creada (área ${area.nombre}, tarea ${tarea.nombre || 'ninguna'}): cliente ${idCliente}, ${fecha} ${inicio}-${fin}, ${modo}, "${motivo}"${materiales.length ? ', materiales: ' + materiales.map(m => m.cantidad + ' ' + m.codigo).join(', ') : ''}`);
  return { numero };
}

// ---------- Servidor ----------
const leerCuerpo = req => new Promise(r => { let d = ''; req.on('data', c => d += c); req.on('end', () => { try { r(JSON.parse(d || '{}')); } catch { r({}); } }); });
const json = (res, st, o) => { res.writeHead(st, { 'Content-Type': 'application/json; charset=utf-8' }); res.end(JSON.stringify(o)); };

http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://localhost');
  try {
    if (u.pathname === '/api/sesion') {
      const conectado = !!sesion && Date.now() < sesion.vence - 60000;
      return json(res, 200, { conectado, mail: sesion?.mail || null, area: conectado ? await areaUsuario() : null });
    }
    if (u.pathname === '/api/login' && req.method === 'POST') { const b = await leerCuerpo(req); await login(String(b.mail || '').trim(), String(b.clave || '')); return json(res, 200, { ok: true, mail: sesion.mail, area: await areaUsuario() }); }
    if (u.pathname === '/api/salir') { sesion = null; try { fs.unlinkSync(ARCHIVO_TOKEN); } catch {} return json(res, 200, { ok: true }); }
    if (u.pathname === '/api/clientes') return json(res, 200, await buscarClientes(u.searchParams.get('q') || ''));
    if (u.pathname === '/api/articulos') return json(res, 200, await buscarArticulos(u.searchParams.get('q') || ''));
    if (u.pathname === '/api/contactos') return json(res, 200, await contactos(u.searchParams.get('idCliente')));
    if (u.pathname === '/api/os' && req.method === 'POST') return json(res, 200, await crearOS(await leerCuerpo(req)));
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    res.end(fs.readFileSync(path.join(__dirname, 'prueba-ordenes-por-voz.html')));
  } catch (e) {
    console.error(e.message);
    json(res, e.status || 500, { error: e.message });
  }
}).listen(8099, '127.0.0.1', () => {
  console.log('Prueba en http://localhost:8099  (cerrá esta ventana para terminar)');
  if (process.platform === 'win32') require('child_process').exec('start "" http://localhost:8099');
});
