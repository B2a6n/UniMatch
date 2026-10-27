package com.unimatch.service;

/**
 * Resumen: Reglas de negocio de registro e inicio de sesión.
 *
 * Valida en el servidor lo mismo que el formulario del frontend (nunca se confía solo en el cliente):
 * nombre (los apellidos son opcionales), rol Alumno/Docente con su dominio institucional,
 * matrícula, fortaleza de contraseña y habilidades. Las contraseñas se guardan con BCrypt.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.Usuario;
import com.unimatch.repository.UsuarioRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class UsuarioService {

    static final String DOMINIO_ESTUDIANTE = "@itsx.edu.mx";
    static final String DOMINIO_DOCENTE = "@xalapa.tecnm.mx";
    private static final int MAX_NOMBRE = 120;
    private static final int MIN_PASSWORD = 6;

    private static final Pattern NOMBRE = Pattern.compile("^[\\p{L}]+( [\\p{L}]+)*$");
    private static final Pattern EMAIL_LOCAL = Pattern.compile("^[a-z0-9._%+-]+$");
    private static final Pattern MATRICULA_ESTUDIANTE = Pattern.compile("^(?=[0-9]*O[0-9]*$).{9}$");
    private static final Pattern MATRICULA_DOCENTE = Pattern.compile("^[a-zA-Z0-9]+$");
    private static final Pattern SIMBOLO = Pattern.compile("[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>/?]");
    private static final String BCRYPT_PREFIX = "$2";

    private final UsuarioRepository usuarioRepository;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public UsuarioService(UsuarioRepository usuarioRepository) {
        this.usuarioRepository = usuarioRepository;
    }

    /**
     * Valida y registra un usuario nuevo. Solo se copian los campos permitidos del payload,
     * así el cliente no puede fijar id, contadores ni otros valores internos.
     */
    @Transactional
    public Usuario registrar(Usuario datos) {
        String nombre = normalizarNombre(datos.getNombre());
        String rol = validarRol(datos.getRol());
        String email = validarEmail(datos.getEmail(), rol);
        validarPassword(datos.getPassword());
        String matricula = validarMatricula(datos.getMatricula(), rol);
        List<String> habilidades = normalizarHabilidades(datos.getHabilidades());

        if (datos.getCarrera() == null || datos.getCarrera().isBlank()) {
            throw ApiException.badRequest("Selecciona tu carrera o departamento.");
        }
        if (usuarioRepository.findByEmail(email).isPresent()) {
            throw ApiException.conflict("El correo ya está registrado");
        }

        Usuario nuevo = Usuario.builder()
                .nombre(nombre)
                .email(email)
                .password(passwordEncoder.encode(datos.getPassword()))
                .rol(rol)
                .carrera(datos.getCarrera().trim())
                .semestre(Usuario.ROL_MAESTRO.equals(rol) ? "docente" : datos.getSemestre())
                .matricula(matricula)
                .habilidades(habilidades)
                .build();
        return usuarioRepository.save(nuevo);
    }

    /**
     * Verifica credenciales. Las cuentas antiguas con contraseña en texto plano
     * se migran a BCrypt de forma transparente en su primer inicio de sesión.
     */
    @Transactional
    public Usuario login(String email, String password) {
        if (email == null || password == null || email.isBlank() || password.isEmpty()) {
            throw ApiException.badRequest("Ingresa tu correo y contraseña.");
        }
        Optional<Usuario> userOpt = usuarioRepository.findByEmail(email.trim().toLowerCase(Locale.ROOT));
        if (userOpt.isEmpty()) {
            throw ApiException.notFound("Usuario no encontrado. Verifica tu correo institucional.");
        }
        Usuario u = userOpt.get();
        String guardada = u.getPassword();
        if (guardada == null) {
            throw ApiException.unauthorized("Contraseña incorrecta. Inténtalo de nuevo.");
        }
        if (guardada.startsWith(BCRYPT_PREFIX)) {
            if (!passwordEncoder.matches(password, guardada)) {
                throw ApiException.unauthorized("Contraseña incorrecta. Inténtalo de nuevo.");
            }
        } else {
            if (!guardada.equals(password)) {
                throw ApiException.unauthorized("Contraseña incorrecta. Inténtalo de nuevo.");
            }
            u.setPassword(passwordEncoder.encode(password));
            usuarioRepository.save(u);
        }
        return u;
    }

    /**
     * Normaliza el nombre completo: recorta y colapsa espacios. Solo se exige al menos
     * un nombre; los apellidos son opcionales (hay personas registradas con un solo apellido o sin él).
     */
    public static String normalizarNombre(String nombre) {
        String limpio = nombre == null ? "" : nombre.trim().replaceAll("\\s+", " ");
        if (limpio.isEmpty()) {
            throw ApiException.badRequest("El nombre es obligatorio.");
        }
        if (limpio.length() > MAX_NOMBRE || !NOMBRE.matcher(limpio).matches()) {
            throw ApiException.badRequest("El nombre y apellidos solo deben contener letras.");
        }
        return limpio;
    }

    /**
     * Limpia la lista de habilidades: quita vacíos y duplicados sin distinguir mayúsculas.
     */
    public static List<String> normalizarHabilidades(List<String> habilidades) {
        Map<String, String> unicas = new LinkedHashMap<>();
        if (habilidades != null) {
            for (String h : habilidades) {
                if (h == null || h.isBlank()) continue;
                String limpia = h.trim();
                unicas.putIfAbsent(limpia.toLowerCase(Locale.ROOT), limpia);
            }
        }
        if (unicas.isEmpty()) {
            throw ApiException.badRequest("Selecciona al menos una habilidad.");
        }
        return new ArrayList<>(unicas.values());
    }

    private String validarRol(String rol) {
        if (!Usuario.ROL_ESTUDIANTE.equals(rol) && !Usuario.ROL_MAESTRO.equals(rol)) {
            throw ApiException.badRequest("Selecciona un rol válido (Estudiante o Maestro).");
        }
        return rol;
    }

    private String validarEmail(String email, String rol) {
        String limpio = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        String dominio = Usuario.ROL_MAESTRO.equals(rol) ? DOMINIO_DOCENTE : DOMINIO_ESTUDIANTE;
        if (!limpio.endsWith(dominio)) {
            String tipo = Usuario.ROL_MAESTRO.equals(rol) ? "docente" : "estudiante";
            throw ApiException.badRequest("El correo debe terminar en " + dominio + " para el rol de " + tipo + ".");
        }
        String local = limpio.substring(0, limpio.length() - dominio.length());
        if (local.isEmpty() || !EMAIL_LOCAL.matcher(local).matches()) {
            throw ApiException.badRequest("El correo institucional tiene un formato inválido.");
        }
        return limpio;
    }

    private void validarPassword(String pw) {
        if (pw == null || pw.length() < MIN_PASSWORD) {
            throw ApiException.badRequest("Contraseña: mínimo " + MIN_PASSWORD + " caracteres.");
        }
        if (!pw.chars().anyMatch(Character::isUpperCase)) {
            throw ApiException.badRequest("Contraseña: debe contener al menos una mayúscula.");
        }
        if (!pw.chars().anyMatch(Character::isDigit)) {
            throw ApiException.badRequest("Contraseña: debe contener al menos un número.");
        }
        if (!SIMBOLO.matcher(pw).find()) {
            throw ApiException.badRequest("Contraseña: debe contener al menos un símbolo.");
        }
    }

    private String validarMatricula(String matricula, String rol) {
        String limpia = matricula == null ? "" : matricula.trim();
        boolean valida = Usuario.ROL_MAESTRO.equals(rol)
                ? MATRICULA_DOCENTE.matcher(limpia).matches()
                : MATRICULA_ESTUDIANTE.matcher(limpia).matches();
        if (!valida) {
            throw ApiException.badRequest(Usuario.ROL_MAESTRO.equals(rol)
                    ? "El número de empleado debe ser alfanumérico."
                    : "La matrícula debe tener 9 caracteres: 8 números y exactamente una letra O (ej: 227O00978).");
        }
        return limpia;
    }
}
