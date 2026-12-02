/**
 * Pruebas del cliente HTTP y utilidades del frontend (firebase-config.js).
 * Ejecutar con: node --test src/test/js
 * El script del navegador se carga en un sandbox `vm` con stubs mínimos de DOM y localStorage.
 */
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SCRIPT = path.join(__dirname, '../../main/resources/static/js/firebase-config.js');

function loadFrontend({ fetchImpl } = {}) {
    const storage = new Map();
    const toasts = [];
    const context = {
        console,
        setTimeout,
        clearTimeout,
        AbortController,
        fetch: fetchImpl,
        window: { location: { hash: '#/dashboard' } },
        localStorage: {
            getItem: k => (storage.has(k) ? storage.get(k) : null),
            setItem: (k, v) => storage.set(k, String(v)),
            removeItem: k => storage.delete(k)
        },
        document: { getElementById: () => null },
        App: { currentUser: { id: 1 }, renderNavbar() {} }
    };
    vm.createContext(context);
    const exported = vm.runInContext(
        fs.readFileSync(SCRIPT, 'utf8') +
        '\n;({ API, Validators, calcMatch, escapeHtml, getInitials, normalizeSkills, imagenDataUrl })',
        context
    );
    // showToast se reemplaza para registrar los mensajes sin DOM
    vm.runInContext('showToast = (m, t) => __toasts.push([m, t]);', Object.assign(context, { __toasts: toasts }));
    return { ...exported, context, storage, toasts };
}

const jsonResponse = (status, body) => ({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
    text: async () => (body === undefined ? '' : JSON.stringify(body))
});

// ---------- Matching ----------

test('calcMatch ignora mayúsculas, espacios y habilidades repetidas (igual que el backend)', () => {
    const { calcMatch } = loadFrontend();
    assert.equal(calcMatch([' java ', 'SQL'], ['Java', 'java', 'sql', 'Python']), 67);
    assert.equal(calcMatch(['Java'], ['java', 'JAVA']), 100);
});

test('calcMatch devuelve 0 sin habilidades requeridas o datos inválidos', () => {
    const { calcMatch } = loadFrontend();
    assert.equal(calcMatch(['Java'], []), 0);
    assert.equal(calcMatch(null, undefined), 0);
    assert.equal(calcMatch(['Java'], 'Java'), 0);
});

// ---------- Registro: nombres y roles ----------

test('nombreCompleto acepta nombres sin apellidos y normaliza espacios', () => {
    const { Validators } = loadFrontend();
    assert.deepEqual({ ...Validators.nombreCompleto('Ana', '', '') }, { nombreCompleto: 'Ana' });
    assert.deepEqual({ ...Validators.nombreCompleto(' María  José ', 'López', '') }, { nombreCompleto: 'María José López' });
});

test('nombreCompleto exige nombre y solo letras', () => {
    const { Validators } = loadFrontend();
    assert.ok(Validators.nombreCompleto('', 'García', 'López').error);
    assert.ok(Validators.nombreCompleto('Ana', 'G4rcía', '').error);
});

test('generarEmailDocente funciona sin apellidos y elimina acentos', () => {
    const { Validators } = loadFrontend();
    assert.equal(Validators.generarEmailDocente('José Luis', 'Pérez', 'Ñúñez'), 'jose.pn@xalapa.tecnm.mx');
    assert.equal(Validators.generarEmailDocente('Rosa', '', ''), 'rosa@xalapa.tecnm.mx');
    assert.equal(Validators.generarEmailDocente('Rosa', 'Díaz', ''), 'rosa.d@xalapa.tecnm.mx');
    assert.equal(Validators.generarEmailDocente('', 'Díaz', ''), '');
    assert.ok(Validators.emailDocente(Validators.generarEmailDocente('Íñigo', 'Ávila', '')));
});

test('el dominio del correo corresponde al rol', () => {
    const { Validators } = loadFrontend();
    assert.ok(Validators.emailValido('227o00978@itsx.edu.mx', 'estudiante'));
    assert.ok(!Validators.emailValido('227o00978@itsx.edu.mx', 'maestro'));
    assert.ok(Validators.emailValido('rosa@xalapa.tecnm.mx', 'maestro'));
});

test('matrícula de estudiante: 9 caracteres con exactamente una O', () => {
    const { Validators } = loadFrontend();
    assert.ok(Validators.matriculaValida('227O00978', 'estudiante'));
    assert.ok(!Validators.matriculaValida('227000978', 'estudiante'));
    assert.ok(!Validators.matriculaValida('227OO0978', 'estudiante'));
    assert.ok(Validators.matriculaValida('EMP123', 'maestro'));
});

// ---------- Utilidades de render ----------

test('escapeHtml escapa también comillas para atributos', () => {
    const { escapeHtml } = loadFrontend();
    assert.equal(escapeHtml(`<img src=x onerror="a('b')">`), '&lt;img src=x onerror=&quot;a(&#39;b&#39;)&quot;&gt;');
    assert.equal(escapeHtml(0), '0');
    assert.equal(escapeHtml(null), '');
});

test('imagenDataUrl detecta el formato real y rechaza Base64 con marcado inyectado', () => {
    const { imagenDataUrl } = loadFrontend();
    assert.equal(imagenDataUrl('iVBORw0KGgoAAAAN'), 'data:image/png;base64,iVBORw0KGgoAAAAN');
    assert.equal(imagenDataUrl('/9j/4AAQ'), 'data:image/jpeg;base64,/9j/4AAQ');
    assert.equal(imagenDataUrl('x" onerror="alert(1)'), null);
    assert.equal(imagenDataUrl('iVBORw0KGgo" onerror="alert(1)'), null);
    assert.equal(imagenDataUrl('PHN2ZyBvbmxvYWQ9YWxlcnQoMSk+'), null); // <svg onload=alert(1)>
    assert.equal(imagenDataUrl(null), null);
});

test('getInitials tolera espacios dobles y nombres de una palabra', () => {
    const { getInitials } = loadFrontend();
    assert.equal(getInitials('Ana'), 'A');
    assert.equal(getInitials('  María   López '), 'ML');
    assert.equal(getInitials(''), '?');
});

// ---------- Cliente HTTP: manejo global de errores ----------

test('PATCH envía el cuerpo JSON y el token', async () => {
    let captured;
    const { API } = loadFrontend({ fetchImpl: async (url, cfg) => { captured = { url, cfg }; return jsonResponse(200, { id: 1 }); } });
    API.setToken('abc');

    const res = await API.patch('/proyectos/1', { tamanoEquipo: 4 });

    assert.equal(res.id, 1);
    assert.equal(captured.cfg.method, 'PATCH');
    assert.equal(captured.cfg.body, '{"tamanoEquipo":4}');
    assert.equal(captured.cfg.headers.Authorization, 'Bearer abc');
});

test('un error del servidor expone su mensaje y código de estado', async () => {
    const { API } = loadFrontend({ fetchImpl: async () => jsonResponse(409, { message: 'Ya enviaste una solicitud a este proyecto.' }) });

    await assert.rejects(API.post('/solicitudes', { proyectoId: 1 }), e => {
        assert.equal(e.message, 'Ya enviaste una solicitud a este proyecto.');
        assert.equal(e.status, 409);
        return true;
    });
});

test('un 401 con sesión activa cierra la sesión y redirige al login', async () => {
    const env = loadFrontend({ fetchImpl: async () => jsonResponse(401, { message: 'Tu sesión expiró. Inicia sesión de nuevo.' }) });
    env.API.setToken('viejo');

    await assert.rejects(env.API.get('/proyectos/sugeridos'));

    assert.equal(env.API.getToken(), null);
    assert.equal(env.context.App.currentUser, null);
    assert.equal(env.context.window.location.hash, '#/login');
    assert.deepEqual([...env.toasts[0]], ['Tu sesión expiró. Inicia sesión de nuevo.', 'error']);
});

test('un 401 en el login no cierra sesión ni redirige', async () => {
    const env = loadFrontend({ fetchImpl: async () => jsonResponse(401, { message: 'Contraseña incorrecta. Inténtalo de nuevo.' }) });
    env.API.setToken('t');

    await assert.rejects(env.API.post('/auth/login', {}), /Contraseña incorrecta/);

    assert.equal(env.API.getToken(), 't');
    assert.equal(env.context.window.location.hash, '#/dashboard');
});

test('sin conexión devuelve un mensaje legible con status 0', async () => {
    const { API } = loadFrontend({ fetchImpl: async () => { throw new TypeError('Failed to fetch'); } });

    await assert.rejects(API.get('/proyectos'), e => e.status === 0 && /No se pudo conectar/.test(e.message));
});

test('aborta las peticiones que exceden el tiempo máximo', async () => {
    const { API } = loadFrontend({
        fetchImpl: (url, cfg) => new Promise((_, reject) => {
            cfg.signal.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'AbortError' })));
        })
    });
    API.REQUEST_TIMEOUT_MS = 20;

    await assert.rejects(API.get('/proyectos'), e => e.status === 0 && /tardó demasiado/.test(e.message));
});

test('respuestas vacías o 204 no rompen el parseo', async () => {
    const { API } = loadFrontend({ fetchImpl: async () => jsonResponse(200, undefined) });
    assert.deepEqual({ ...(await API.delete('/proyectos/1')) }, { success: true });

    const api204 = loadFrontend({ fetchImpl: async () => ({ ok: true, status: 204, text: async () => '' }) }).API;
    assert.equal(await api204.delete('/proyectos/1'), null);
});

test('getStoredUser tolera datos corruptos en localStorage', () => {
    const env = loadFrontend();
    env.storage.set('unimatch_user', '{no-json');
    assert.equal(env.API.getStoredUser(), null);
});
