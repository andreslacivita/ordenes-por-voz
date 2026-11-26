# Órdenes por voz (Action Sales)

App Android: la primera vez pide mail y contraseña de Action Sales y los guarda cifrados en el teléfono.
Después, botón **Hablar** y diálogo por voz:

1. "¿Qué querés hacer?" → "orden de servicio"
2. "¿A qué cliente?" → lo busca en Action Sales (si hay varios, pregunta cuál)
3. "¿El contacto es X?" → sí, o el nombre de otro
4. "Decime el motivo"
5. "¿Es remoto o presencial?"
6. "¿Hora de inicio y de fin?" → entiende "de 9 a 11", "9:30", "dos y media de la tarde", "mañana de 10 a 12"
7. "¿Lleva materiales?" → si sí: material (lo busca en Action Sales), cantidad, "¿Algún otro?"
8. Repite todo y pregunta "¿La creo?" → crea la O/S (sin ticket) y dice el número

Área: la del usuario logueado (GET /Usuarios + /Areas). Tarea: "Soporte IT" si el área la tiene, si no "Consultoría", si no ninguna. Materiales solo si el área los usa (Técnica). "Volver" va al paso anterior; en "¿La creo?", "no" pregunta qué cambiar. "Cancelar" corta el diálogo.

## Cómo se conecta a Action Sales

Igual que la web: login en `auth.actionsales.com.ar` (cookie `AccessToken`, dura ~24 h; al vencer vuelve a entrar
con lo guardado) y la API interna `api.actionsales.com.ar/api/v2` (`Clientes/Buscador`, `Contactos`,
`TiposTareaOS`, `OS/GuardarOSCRM`). La API pública con ApiKey no permite crear O/S.

- `actionsales/ActionSalesWeb.kt`: conexión real (activa).
- `actionsales/ActionSalesFalso.kt`: clientes inventados (`USAR_DATOS_DE_PRUEBA=true` en `app/build.gradle.kts`).
- `voz/Conversacion.kt` y `voz/Horarios.kt`: el diálogo, sin dependencias de Android (tests en `app/src/test`).
- `prueba-pc/`: la misma app en una página web para probar en la PC (`iniciar-prueba-voz.bat`, necesita Node).

## Compilar

GitHub Actions (`.github/workflows/apk.yml`) compila el APK en cada push y lo deja para bajar en la pestaña
Actions → la última ejecución → "ordenes-por-voz-apk".
Con Android Studio: abrir la carpeta y Run.

Para instalarlo, el teléfono tiene que permitir "instalar apps de origen desconocido".
