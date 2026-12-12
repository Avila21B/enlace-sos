# Enlace SOS: chat y alertas por Bluetooth, sin internet

App Android para hablar con tu familia cuando no hay internet ni señal: los mensajes viajan de celular a celular por Bluetooth. Está pensada para sismos, cortes de luz o cualquier emergencia en la que estén relativamente cerca.

## ⬇️ Descargar

### [Descargar EnlaceSOS.apk](https://github.com/Avila21B/enlace-sos/releases/latest/download/EnlaceSOS.apk)

Gratis, sin anuncios y sin cuentas. Necesitas Android 6.0 o más reciente. **No funciona en iPhone.**

> Es una versión de prueba (beta). Pruébala con tu familia **antes** de una emergencia.

### Cómo instalarla en tu celular

1. Abre el enlace de arriba **desde el celular** y descarga el archivo `EnlaceSOS.apk`. Si Chrome avisa que el archivo puede ser dañino, toca **Descargar de todos modos**.
2. Abre el archivo descargado (desde la notificación o desde la app *Archivos* → *Descargas*).
3. Android dirá que no permite instalar apps de origen desconocido. Toca **Configuración**, activa **Permitir de esta fuente** y vuelve atrás.
4. Toca **Instalar**. Si aparece **Play Protect**, toca **Más detalles → Instalar de todos modos**. El aviso sale porque la app no viene de la Play Store.
5. Abre **Enlace SOS**, escribe tu nombre y acepta todos los permisos: Bluetooth, ubicación y notificaciones. Sin ellos no puede encontrar a tu familia.

Cada persona que quiera comunicarse tiene que instalarla en su propio celular. También puedes pasarle el archivo por WhatsApp o cable.

## Qué hace

**Chat familiar**
- Chat grupal: lo que escribes llega a todos los conectados.
- **Relevo**: si un familiar queda entre tú y otro, reenvía los mensajes. Así llegan más lejos que el alcance de un solo teléfono (hasta 5 saltos).
- **Entrega diferida**: si alguien estaba lejos, al volver a conectarse recibe los mensajes de las últimas 2 horas, SOS incluidos.
- **Reconexión automática**: después de la primera vez, los teléfonos se vuelven a conectar solos cuando están cerca, aunque la app esté cerrada.
- Historial guardado en el teléfono.

**Alcance**
- **Radar familiar** (Bluetooth de baja energía): distancia aproximada a cada familiar, en vivo, con barra de señal.
- Resumen con el familiar más lejano y la calidad de la señal.
- **Aviso de alejamiento**: vibra y avisa si la señal con alguien se vuelve débil.
- Búsqueda de teléfonos cercanos con su intensidad de señal.
- Calibración: mantén presionado un dispositivo estando a 1 metro para que las distancias sean más precisas.

**Emergencia**
- **Botón SOS** (hay que mantenerlo presionado 2 s): envía tu ubicación GPS y tu batería. En los otros teléfonos suena una alarma y aparece una alerta.
- Mensajes rápidos: "Estoy bien", "Estoy herido/a", "Estoy atrapado/a", "¿Dónde están?"…
- Ubicación: el GPS funciona sin internet. Cuando recibes una ubicación, la app te dice **a cuántos metros y en qué dirección** está tu familiar (norte, sureste…).
- Linterna que parpadea S.O.S. en Morse y una sirena fuerte.
- Ficha médica (tipo de sangre, alergias…) que puedes enviar a todos.
- Accesos para marcar a Policía 105, Bomberos 116 y SAMU 106 (Perú). Estas llamadas necesitan señal de celular, no internet.

## Alcance real

| Situación | Alcance aproximado |
|---|---|
| Dentro de casa, con paredes | 10–20 m |
| Al aire libre, sin obstáculos | 30–80 m |
| Con un familiar en medio haciendo de puente | se suma el alcance de cada tramo |

La distancia que muestra la app es una estimación. Los cuerpos, los bolsillos y las paredes la alteran.

## Compilarla tú mismo (para programadores)

Con Java 17 y el SDK de Android instalados:

```powershell
.\gradlew.bat assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

**Con Android Studio:**

1. Instala **Android Studio** (gratis): https://developer.android.com/studio
2. Abre la carpeta `enlace-sos` con *File → Open*. La primera vez descarga lo necesario, así que tarda unos minutos.
3. Conecta tu celular por USB con la **depuración USB** activada (Ajustes → Acerca del teléfono → toca 7 veces "Número de compilación" → Opciones de desarrollador → Depuración USB).
4. Pulsa ▶ **Run**.

Para pasarla a tu familia sin cable: *Build → Build App Bundle(s) / APK(s) → Build APK(s)*. El archivo queda en `app/build/outputs/apk/debug/app-debug.apk`. Envíalo y ábrelo en cada teléfono, aceptando "instalar apps de origen desconocido".

## Primer uso (háganlo antes de una emergencia)

1. Cada uno abre la app, pone su nombre y acepta los permisos (Bluetooth, ubicación, notificaciones).
2. Un teléfono toca **Hacerme visible**. El otro, en la pestaña **Alcance**, toca **Buscar** y luego el nombre del primero.
3. Listo: quedan guardados como familia y se reconectan solos cuando estén cerca.
4. Si el teléfono tiene "ahorro de batería" agresivo (Xiaomi, Huawei, Samsung…), quita la restricción de batería para Enlace SOS. Así sigue funcionando con la pantalla apagada.

## Limitaciones

- **Solo Android** (6.0 o más). iPhone no permite este tipo de conexión Bluetooth entre apps.
- Bluetooth clásico admite unas 7 conexiones simultáneas por teléfono.
- Mantener la red activa gasta algo de batería. Puedes apagarla desde la notificación o el menú.
- Los mensajes no van cifrados de extremo a extremo. Están pensados para emergencias familiares, no para información sensible.

## Estructura

```
app/src/main/java/com/enlacesos/app/
  Hub.kt          red Bluetooth: conexiones, relevo, sincronización, reconexión
  Radar.kt        radar de distancia por Bluetooth de baja energía
  Range.kt        señal (RSSI) → distancia aproximada
  MeshService.kt  servicio que mantiene la red con la pantalla apagada
  Loc.kt          GPS sin internet
  Alerts.kt       notificaciones, alarma y vibración
  Tools.kt        linterna SOS y sirena
  ChatTab / NearbyTab / SosTab   las tres pestañas
```
