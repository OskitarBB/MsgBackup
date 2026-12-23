# MsgBackup

![Android API](https://img.shields.io/badge/Android-API%2026%2B-A35136?style=flat-square)
![Versión](https://img.shields.io/badge/versi%C3%B3n-1.4.4-A35136?style=flat-square)
![Java](https://img.shields.io/badge/Java-nativo-78644F?style=flat-square)

**Archivo personal de mensajes y multimedia para Android.**

MsgBackup conserva, en el dispositivo, información de las notificaciones de aplicaciones autorizadas y copias de archivos multimedia que el usuario puede acceder y decide conservar. Es una aplicación independiente: no modifica WhatsApp ni utiliza su base de datos privada.

## Funciones

| Área | Funcionalidad |
| --- | --- |
| Chats | Historial local, búsqueda y agrupación de conversaciones. |
| Cambios de mensajes | Registro de versiones editadas y marcas de eliminación cuando existe evidencia en las notificaciones. |
| Archivos | Biblioteca de imágenes, stickers, videos, audios y documentos; importación manual. |
| Multimedia automática | Copia de archivos nuevos en carpetas compartidas autorizadas de WhatsApp y WhatsApp Business. Intenta asociarlos a la conversación mediante coincidencias verificables. |
| Estados | Importación de imágenes y videos que el usuario tiene permiso para conservar. |
| Respaldos | Exportación y restauración de copias locales cifradas en formato `.mbk`. |
| Apariencia | Diseño Linen con modos claro, oscuro y del sistema. |
| Diagnóstico | Indicadores de captura, procesamiento y rendimiento. |

> La captura depende del contenido que Android y la aplicación de origen publican en las notificaciones. No recupera mensajes que nunca recibió ni contenido privado o de visualización única. La disponibilidad y asociación automática de multimedia no están garantizadas: los archivos ambiguos pueden quedar en la biblioteca para una asociación manual.

## Arquitectura

- **Interfaz:** Java, vistas nativas de Android y RecyclerView.
- **Persistencia:** SQLite y almacenamiento local de archivos.
- **Captura:** `NotificationListenerService` con autorización explícita del usuario.
- **Multimedia:** Storage Access Framework y acceso ampliado opcional a almacenamiento compartido.
- **Respaldos:** AES-GCM con derivación de clave PBKDF2-HMAC-SHA256 y contraseña elegida por el usuario.
- **Pruebas:** módulo auxiliar `fixture`, instrumentación y comprobaciones de cifrado.

```text
app/                      Aplicación Android
  src/main/java/          Captura, historial, multimedia e interfaz
  src/main/res/           Temas y recursos visuales
  src/androidTest/        Pruebas de instrumentación
fixture/                  Aplicación de datos de prueba
tests/host/               Comprobaciones ejecutadas en el host
gradle/                   Wrapper y configuración de Java
```

## Desarrollo

### Requisitos

- Android Studio con Android SDK 34.
- Dispositivo o emulador Android 8.0 (API 26) o superior.
- JDK configurado para el daemon de Gradle (Java 25 en el proyecto actual).
- Git.

| Configuración | Valor |
| --- | --- |
| Application ID | `com.msgbackup.app` |
| Versión | 1.4.4 (versionCode 16) |
| Min / Target / Compile SDK | 26 / 34 / 34 |
| Gradle / AGP | 9.6.0 / 9.5.3 |

Clona el repositorio si tienes acceso y abre la carpeta en Android Studio:

```powershell
git clone https://github.com/OskitarBB/MsgBackup.git
cd MsgBackup
git switch development
.\gradlew.bat :app:assembleDebug
```

Para validar la compilación y el análisis estático:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

Para pruebas de instrumentación, utiliza exclusivamente un emulador de QA sin datos personales. Desde Android Studio, selecciona el emulador al ejecutar las pruebas de `app/src/androidTest`.

### Ramas

- `main`: código estable revisado.
- `development`: desarrollo activo.
- `feature/*`: ramas opcionales para cambios independientes.
- `vX.Y.Z`: etiquetas de versiones.

Consulta el [CHANGELOG](CHANGELOG.md) para conocer la evolución del proyecto.

## Privacidad y seguridad

La captura de notificaciones requiere consentimiento y selección de las fuentes. La copia automática de multimedia utiliza almacenamiento compartido autorizado, no directorios privados de otras aplicaciones. Los permisos y las exclusiones deben revisarse desde los ajustes de MsgBackup.

Los respaldos cifrados requieren su contraseña para restaurarse. Las claves de firma, contraseñas, archivos de configuración locales, datos personales y APK generadas deben mantenerse fuera del historial Git. La carpeta `.signing/` está excluida.

## Estado

La versión 1.4.4 mejora la biblioteca y la asociación multimedia. Queda pendiente validar en dispositivos reales la consistencia y velocidad de asociación de videos, notas de voz y PDF, y continuar refinando la detección de avisos técnicos.

Desarrollado por **Oscar Guerrero**.
