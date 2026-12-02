/**
 * ============================================
 * Archivo: firebase-config.js (Histórico/API Client)
 * Resumen: Objeto central (API) para todas las comunicaciones con el servidor.
 * Aunque mantiene el nombre histórico 'firebase-config.js', actualmente 
 * reemplaza el SDK de Firebase implementando llamadas HTTP REST al backend Spring Boot.
 * ============================================
 */
// Objeto central para todas las comunicaciones con el servidor
const API = {
    // URL base del backend: en desarrollo local se usa el mismo servidor; en producción, Render
    BASE_URL: (typeof location !== 'undefined' && ['localhost', '127.0.0.1'].includes(location.hostname))
        ? '/api'
        : 'https://unimatch-web.onrender.com/api',

    /**
     * Obtiene el token de autenticación actual del localStorage.
     */
    getToken() {
        return localStorage.getItem('unimatch_token');
    },

    /**
     * Guarda el token de autenticación en el localStorage.
     * @param {string} token - El JWT o token de sesión.
     */
    setToken(token) {
        localStorage.setItem('unimatch_token', token);
    },

    /**
     * Elimina los datos de sesión (token y usuario) del localStorage.
     */
    clearToken() {
        localStorage.removeItem('unimatch_token');
        localStorage.removeItem('unimatch_user');
    },

    getStoredUser() {
        try {
            const u = localStorage.getItem('unimatch_user');
            return u ? JSON.parse(u) : null;
        } catch (e) {
            return null; // Dato corrupto en localStorage: se ignora y se pide iniciar sesión
        }
    },

    setStoredUser(user) {
        localStorage.setItem('unimatch_user', JSON.stringify(user));
    },

    // Tiempo máximo de espera por petición. Render "despierta" el servidor en frío (~50 s).
    REQUEST_TIMEOUT_MS: 60000,

    /**
     * Función genérica para peticiones fetch HTTP con manejo global de errores.
     * - Adjunta el token de sesión y serializa el cuerpo JSON (POST, PUT, PATCH).
     * - Aborta si el servidor no responde en REQUEST_TIMEOUT_MS.
     * - Si el servidor responde 401 con una sesión activa, la cierra y redirige al login.
     * - Lanza Error con un mensaje legible y la propiedad `status` (0 = sin conexión).
     * @param {string} method - GET, POST, PUT, PATCH, DELETE.
     * @param {string} endpoint - Ruta relativa del endpoint.
     * @param {Object} data - Datos JSON a enviar (opcional).
     */
    async request(method, endpoint, data = null) {
        const headers = {
            'Content-Type': 'application/json'
        };
        const token = this.getToken();
        if (token) headers['Authorization'] = 'Bearer ' + token;

        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), this.REQUEST_TIMEOUT_MS);
        const config = { method, headers, signal: controller.signal };
        if (data !== null && ['POST', 'PUT', 'PATCH'].includes(method)) {
            config.body = JSON.stringify(data);
        }

        let res;
        try {
            res = await fetch(this.BASE_URL + endpoint, config);
        } catch (e) {
            const msg = e.name === 'AbortError'
                ? 'El servidor tardó demasiado en responder. Intenta de nuevo en unos segundos.'
                : 'No se pudo conectar al servidor. Revisa tu conexión a internet.';
            throw API._error(msg, 0);
        } finally {
            clearTimeout(timer);
        }

        if (!res.ok) {
            let errorMsg;
            try {
                const errorData = await res.json();
                errorMsg = errorData.message || errorData.error;
            } catch (e) {
                // La respuesta de error no es JSON; se usa un mensaje según el código
            }
            if (!errorMsg) {
                if (res.status === 401) errorMsg = 'No autorizado: inicia sesión de nuevo.';
                else if (res.status === 403) errorMsg = 'No tienes permiso para realizar esta acción.';
                else if (res.status === 404) errorMsg = 'Recurso no encontrado';
                else errorMsg = `Error del servidor (${res.status})`;
            }
            if (res.status === 401 && token && !endpoint.startsWith('/auth/login')) {
                API._handleSessionExpired(errorMsg);
            }
            throw API._error(errorMsg, res.status);
        }

        if (res.status === 204) return null;
        const text = await res.text();
        if (!text) return { success: true };
        try {
            return JSON.parse(text);
        } catch (e) {
            return { success: true };
        }
    },

    _error(message, status) {
        const err = new Error(message);
        err.status = status;
        return err;
    },

    /**
     * Cierra la sesión local cuando el servidor indica que el token ya no es válido.
     */
    _handleSessionExpired(message) {
        API.clearToken();
        if (typeof App !== 'undefined' && App.currentUser) {
            App.currentUser = null;
            App.renderNavbar();
            showToast(message || 'Tu sesión expiró. Inicia sesión de nuevo.', 'error');
            window.location.hash = '#/login';
        }
    },

    // Shorthands para los diferentes métodos HTTP
    get(endpoint) { return this.request('GET', endpoint); },
    post(endpoint, data) { return this.request('POST', endpoint, data); },
    put(endpoint, data) { return this.request('PUT', endpoint, data); },
    patch(endpoint, data) { return this.request('PATCH', endpoint, data); },
    delete(endpoint) { return this.request('DELETE', endpoint); },

    /**
     * Sube un archivo de imagen al servidor utilizando FormData y formato multipart.
     * @param {string} endpoint - Ruta del endpoint.
     * @param {File} file - El archivo a subir.
     */
    async uploadImage(endpoint, file) {
        const headers = {};
        const token = this.getToken();
        if (token) headers['Authorization'] = 'Bearer ' + token;

        const formData = new FormData();
        formData.append('file', file);

        const res = await fetch(this.BASE_URL + endpoint, {
            method: 'POST',
            headers,
            body: formData
        });

        const json = await res.json();
        if (!res.ok) throw new Error(json.message || 'Error al subir imagen');
        return json;
    }
};

// ============================================
// Utilidades globales: Funciones auxiliares disponibles en toda la app
// ============================================

const TOAST_DURATION_MS = 3500;
const TOAST_ACTION_DURATION_MS = 6000;

/**
 * Muestra una notificación temporal flotante en la pantalla.
 * El mensaje se inserta como texto (nunca como HTML) para evitar inyección de código.
 * @param {string} message - El mensaje a mostrar.
 * @param {string} type - Tipo de notificación ('info', 'success', 'error').
 * @param {{label: string, onClick: Function}} [action] - Botón opcional (ej. "Deshacer").
 */
function showToast(message, type = 'info', action = null) {
    const container = document.getElementById('toast-container');
    if (!container) return;
    const toast = document.createElement('div');
    toast.className = `toast toast-${type}`;
    const icons = { success: '✅', error: '❌', info: 'ℹ️' };
    const icon = document.createElement('span');
    icon.textContent = icons[type] || 'ℹ️';
    const text = document.createElement('span');
    text.textContent = message;
    toast.append(icon, text);

    const duration = action ? TOAST_ACTION_DURATION_MS : TOAST_DURATION_MS;
    if (action) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'toast-action';
        btn.textContent = action.label;
        btn.onclick = () => { toast.remove(); action.onClick(); };
        toast.appendChild(btn);
        // La animación de salida se retrasa para dar tiempo a pulsar la acción
        toast.style.animationDelay = `0s, ${(duration - 500) / 1000}s`;
    }
    container.appendChild(toast);
    setTimeout(() => toast.remove(), duration);
}

/**
 * Modal de confirmación reutilizable. Devuelve una promesa que se resuelve en true
 * si el usuario confirma y false si cancela (botón, clic fuera o tecla Escape).
 * @param {{title: string, message: string, confirmText?: string, cancelText?: string, variant?: string}} opts
 */
function confirmDialog({ title, message, confirmText = 'Confirmar', cancelText = 'Cancelar', variant = 'primary' }) {
    return new Promise(resolve => {
        const overlay = document.createElement('div');
        overlay.className = 'modal-overlay';
        overlay.setAttribute('role', 'dialog');
        overlay.setAttribute('aria-modal', 'true');
        overlay.innerHTML = `
            <div class="modal-box">
                <h3></h3>
                <p class="text-dim confirm-message"></p>
                <div class="modal-actions">
                    <button type="button" class="btn btn-secondary" data-action="cancel"></button>
                    <button type="button" class="btn btn-${variant}" data-action="confirm"></button>
                </div>
            </div>`;
        overlay.querySelector('h3').textContent = title;
        overlay.querySelector('.confirm-message').textContent = message;
        overlay.querySelector('[data-action="cancel"]').textContent = cancelText;
        overlay.querySelector('[data-action="confirm"]').textContent = confirmText;

        const close = (result) => {
            document.removeEventListener('keydown', onKey);
            overlay.remove();
            resolve(result);
        };
        const onKey = (e) => { if (e.key === 'Escape') close(false); };
        overlay.addEventListener('click', (e) => {
            if (e.target === overlay) { close(false); return; }
            const actionBtn = e.target.closest('[data-action]');
            if (actionBtn) close(actionBtn.dataset.action === 'confirm');
        });
        document.addEventListener('keydown', onKey);
        document.body.appendChild(overlay);
        requestAnimationFrame(() => overlay.classList.add('active'));
        overlay.querySelector('[data-action="confirm"]').focus();
    });
}

/**
 * Ejecuta una acción asíncrona mostrando un estado de carga en el botón
 * (deshabilitado + texto temporal) y evitando dobles clics.
 * Restaura el botón al terminar, salvo que la acción ya lo haya cambiado (ej. a "Enviado").
 */
async function withLoading(btn, loadingText, fn) {
    if (!btn) return fn();
    if (btn.disabled) return undefined;
    const original = btn.innerHTML;
    btn.disabled = true;
    btn.textContent = loadingText;
    try {
        return await fn();
    } finally {
        if (btn.isConnected && btn.textContent === loadingText) {
            btn.disabled = false;
            btn.innerHTML = original;
        }
    }
}

/**
 * Genera iniciales a partir de un nombre completo (ej. "Juan Pérez" -> "JP").
 */
function getInitials(name) {
    if (!name) return '?';
    return name.trim().split(/\s+/).filter(Boolean).map(w => w[0]).join('').toUpperCase().slice(0, 2) || '?';
}

/**
 * Formatea una fecha a un estilo local corto (ej. "10 oct 2023").
 */
function formatDate(dateStr) {
    if (!dateStr) return '';
    const date = new Date(dateStr);
    return date.toLocaleDateString('es-MX', { day: 'numeric', month: 'short', year: 'numeric' });
}

/**
 * Extrae y formatea solo la hora de una fecha (ej. "14:30").
 */
function formatTime(dateStr) {
    if (!dateStr) return '';
    const date = new Date(dateStr);
    return date.toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit' });
}

/**
 * Normaliza una lista de habilidades: recorta espacios, pasa a minúsculas y elimina vacíos y repetidos.
 */
function normalizeSkills(skills) {
    if (!Array.isArray(skills)) return [];
    return [...new Set(skills.filter(s => typeof s === 'string').map(s => s.trim().toLowerCase()).filter(Boolean))];
}

/**
 * Calcula el porcentaje de coincidencia (match): habilidades requeridas que el usuario posee.
 * Usa la misma regla que el backend (MatchingService.calcularMatch) para que los valores coincidan.
 */
function calcMatch(userSkills, projectSkills) {
    const required = normalizeSkills(projectSkills);
    if (required.length === 0) return 0;
    const own = new Set(normalizeSkills(userSkills));
    const matches = required.filter(s => own.has(s));
    return Math.round((matches.length / required.length) * 100);
}

/**
 * MÉTODO DE PRUEBA DE CONGRUENCIA ESTADÍSTICA: Similitud del Coseno
 * 
 * Este método trata las habilidades como vectores en un espacio multidimensional 
 * y calcula el coseno del ángulo entre ellos.
 */
function calcMatchCosineSimilarity(userSkills, projectSkills) {
    if (!userSkills || !projectSkills || projectSkills.length === 0) return 0;

    // 1. Crear un corpus único de todas las habilidades involucradas
    const allSkillsSet = new Set([
        ...userSkills.map(s => s.toLowerCase()), 
        ...projectSkills.map(s => s.toLowerCase())
    ]);
    const corpus = Array.from(allSkillsSet);

    // 2. Crear los vectores (1 si tiene la habilidad, 0 si no)
    const vectorUser = corpus.map(skill => userSkills.map(s => s.toLowerCase()).includes(skill) ? 1 : 0);
    const vectorProject = corpus.map(skill => projectSkills.map(s => s.toLowerCase()).includes(skill) ? 1 : 0);

    // 3. Calcular el producto punto
    let dotProduct = 0;
    for (let i = 0; i < corpus.length; i++) {
        dotProduct += vectorUser[i] * vectorProject[i];
    }

    // 4. Calcular la magnitud de cada vector
    const magnitudeUser = Math.sqrt(vectorUser.reduce((sum, val) => sum + (val * val), 0));
    const magnitudeProject = Math.sqrt(vectorProject.reduce((sum, val) => sum + (val * val), 0));

    if (magnitudeUser === 0 || magnitudeProject === 0) return 0;

    // 5. Calcular la similitud del coseno y convertirla a porcentaje (0-100)
    const cosineSimilarity = dotProduct / (magnitudeUser * magnitudeProject);
    
    return Math.round(cosineSimilarity * 100);
}

/**
 * Genera el HTML para un sistema de calificación de estrellas visual (1 a 5).
 */
function renderStars(n, max = 5) {
    let html = '';
    for (let i = 1; i <= max; i++) {
        html += `<span class="${i <= n ? '' : 'star-empty'}">★</span>`;
    }
    return html;
}

/**
 * Escapa texto para insertarlo de forma segura en HTML, incluidas comillas (atributos).
 */
function escapeHtml(str) {
    if (str === null || str === undefined) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

// Prefijos Base64 de los bytes iniciales de cada formato de imagen permitido en el chat
const FIRMAS_IMAGEN = [
    ['/9j/', 'image/jpeg'],
    ['iVBORw0KGgo', 'image/png'],
    ['R0lGOD', 'image/gif'],
    ['UklGR', 'image/webp']
];

/**
 * Construye el data URL de una imagen del chat solo si es Base64 estricto de un formato permitido.
 * Devuelve null en cualquier otro caso (p. ej. texto con comillas o etiquetas inyectadas).
 */
function imagenDataUrl(base64) {
    if (typeof base64 !== 'string' || !/^[A-Za-z0-9+/]+={0,2}$/.test(base64)) return null;
    const firma = FIRMAS_IMAGEN.find(([prefijo]) => base64.startsWith(prefijo));
    return firma ? `data:${firma[1]};base64,${base64}` : null;
}

// Validaciones: Colección de utilidades para verificar inputs del usuario
const Validators = {
    soloLetras(str) {
        return /^[a-zA-ZáéíóúÁÉÍÓÚñÑüÜ\s]+$/.test(str);
    },

    /**
     * Construye el nombre completo. El nombre es obligatorio; los apellidos son opcionales.
     * Devuelve { nombreCompleto } o { error } con el motivo.
     */
    nombreCompleto(nombre, apePat, apeMat) {
        const partes = [nombre, apePat, apeMat].map(p => (p || '').trim().replace(/\s+/g, ' '));
        if (!partes[0]) return { error: 'El nombre es obligatorio.' };
        if (partes.some(p => p && !Validators.soloLetras(p))) {
            return { error: 'El nombre y apellidos solo deben contener letras.' };
        }
        return { nombreCompleto: partes.filter(Boolean).join(' ') };
    },

    /**
     * Genera el correo docente: primer_nombre.iniciales_apellidos@xalapa.tecnm.mx.
     * Funciona sin apellidos y quita acentos/ñ para que el correo sea válido.
     */
    generarEmailDocente(nombre, apePat, apeMat) {
        const limpiar = s => (s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z]/g, '');
        const primerNombre = limpiar((nombre || '').trim().split(/\s+/)[0]);
        if (!primerNombre) return '';
        const iniciales = [apePat, apeMat].map(a => limpiar(a).charAt(0)).join('');
        return `${primerNombre}${iniciales ? '.' + iniciales : ''}@xalapa.tecnm.mx`;
    },

    emailEstudiante(email) {
        return /^[a-zA-Z0-9._%+-]+@itsx\.edu\.mx$/.test(email);
    },

    emailDocente(email) {
        return /^[a-zA-Z0-9._%+-]+@xalapa\.tecnm\.mx$/.test(email);
    },

    emailValido(email, rol) {
        if (rol === 'maestro') return Validators.emailDocente(email);
        return Validators.emailEstudiante(email);
    },

    dominioEsperado(rol) {
        return rol === 'maestro' ? '@xalapa.tecnm.mx' : '@itsx.edu.mx';
    },

    passwordFuerte(pw) {
        if (pw.length < 6) return 'Mínimo 6 caracteres';
        if (!/[A-Z]/.test(pw)) return 'Debe contener al menos una mayúscula';
        if (!/[0-9]/.test(pw)) return 'Debe contener al menos un número';
        if (!/[!@#$%^&*()_+\-=\[\]{};':"\\|,.<>\/?]/.test(pw)) return 'Debe contener al menos un símbolo (!@#$%...)';
        return null; // válida
    },

    matriculaValida(mat, rol) {
        if (!mat) return false;
        if (rol === 'maestro') {
            return /^[a-zA-Z0-9]+$/.test(mat);
        }
        // Rol estudiante: exactamente 9 caracteres, exactamente una 'O' mayúscula, el resto dígitos
        const tieneUnaO = (mat.match(/O/g) || []).length === 1;
        const soloDigitosYO = /^[0-9O]+$/.test(mat);
        return mat.length === 9 && tieneUnaO && soloDigitosYO;
    },

    // Filtro de contenido inapropiado
    _forbiddenWords: ["puta", "pendejo", "mierda", "verga", "culero", "pito", "chingar", "droga", "marihuana", "cocaína", "arma", "violencia", "robo", "plagio", "estafa", "hacker", "hacking", "fraude", "bastardo", "idiota"],
    
    contieneProfanidad(text) {
        if (!text) return false;
        const lowText = text.toLowerCase();
        for (const word of Validators._forbiddenWords) {
            if (lowText.includes(word)) return word;
        }
        return null;
    }
};
