package com.unimatch.controller;

/**
 * Resumen: Controlador REST para la autenticación y registro de usuarios.
 *
 * Gestiona el inicio de sesión, el registro de nuevos usuarios y la obtención
 * de los datos de la sesión actual mediante un token firmado.
 * Las validaciones de negocio viven en UsuarioService.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.*;
import com.unimatch.repository.*;
import com.unimatch.service.AuthTokenService;
import com.unimatch.service.UsuarioService;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private UsuarioRepository usuarioRepository;
    @Autowired
    private UsuarioService usuarioService;
    @Autowired
    private AuthTokenService tokenService;

    /**
     * Registra un nuevo usuario en el sistema (Alumno o Docente).
     * Valida rol, dominio del correo, matrícula y contraseña; el correo debe ser único.
     */
    @PostMapping("/registro")
    public ResponseEntity<?> registro(@RequestBody Usuario usuario) {
        Usuario guardado = usuarioService.registrar(usuario);
        return ResponseEntity.ok(Map.of("token", tokenService.generate(guardado.getId()), "usuario", guardado));
    }

    /**
     * Autentica al usuario mediante correo y contraseña y retorna un token de sesión firmado.
     */
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req) {
        Usuario u = usuarioService.login(req.getEmail(), req.getPassword());
        return ResponseEntity.ok(Map.of("token", tokenService.generate(u.getId()), "usuario", u));
    }

    /**
     * Retorna la información del usuario actual basada en el token enviado en la cabecera.
     */
    @GetMapping("/me")
    public Usuario me(@RequestHeader(value = "Authorization", required = false) String token) {
        Long id = tokenService.requireUserId(token);
        return usuarioRepository.findById(id)
                .orElseThrow(() -> ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo."));
    }
}

// Clase de transferencia de datos (DTO) para recibir las credenciales de inicio de sesión
@Data
class LoginRequest {
    private String email;
    private String password;
}
