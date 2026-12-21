# Freno (Android)

App nativa en Kotlin + Jetpack Compose que implementa `PLAN.md` en Android
(Galaxy S25 Ultra, Android 15). Los datos viven solo en el teléfono (Room / SQLite).
El permiso de Internet existe solo para Freno Satélite por el wifi de la casa: la app
solo habla con direcciones de la red local y nada sale de la casa.

## Dos apps desde el mismo código

| Variante | App | Para qué |
|---|---|---|
| `principalDebug` | Freno (`co.freno.app`) | Tu Freno de siempre. Mismo id: se actualiza sin perder datos. |
| `sateliteDebug` | Freno Satélite (`co.freno.app.satelite`, ícono azul) | El celular de tu mamá u otra persona a cargo. |

En Android Studio, la variante se elige en *Build > Select Build Variant*.

## Módulos

| Módulo | Qué contiene |
|---|---|
| `core/` | Kotlin puro, sin Android. Modelo de datos, `Money` (formato COP), `BudgetCalculator` (presupuesto del mes, modo rescate) y la semilla. Toda la lógica de dinero va aquí, con pruebas. |
| `app/` | App Android: base de datos Room, repositorio que precarga la semilla en el primer arranque y la pantalla de Inicio en Compose. |

## Cómo abrirlo

1. Abre esta carpeta en Android Studio (Ladybug o más nuevo). Sincroniza Gradle.
2. Conecta el S25 Ultra con depuración USB activa y pulsa ▶ Run.
3. Pruebas de la lógica: `./gradlew :core:test`.

Con la semilla, el Inicio muestra el modo rescate con un déficit de $ 675.968.

## Equivalencias con PLAN.md

El plan original describía una PWA (React + Dexie). En Android se usa:
React → Jetpack Compose, Dexie/IndexedDB → Room, `src/lib/*.ts` → módulo `core`,
Vitest → JUnit, `date-fns-tz` → `java.time` con `America/Bogota`.

## Qué hace (v1.8)

- **Inicio**: modo rescate, vida de hoy (baja con cada gasto variable), restante del mes, ingresos extra y "Dinero que no gastaste".
- **Quiero gastar**: teclado grande, categoría, método (efectivo, débito o cada tarjeta con cuotas) y el freno en vivo con máx. 3 métricas. Botones Pausar 24 h / No lo compro / Confirmar (con "¿Seguro?").
- **Movimientos**: gastos del mes (toca uno para editar o eliminar), compras en pausa con cuenta regresiva y "¿Todavía lo quieres?", e ingresos extra.
- **Ajustes**: ingreso y horas de trabajo, gastos fijos y categorías (agregar, editar, quitar) y deudas: agregar tarjetas o créditos, editar saldo, pago, cargos y tasa, y eliminarlas al saldarlas.
- **Copia de seguridad**: Ajustes → Exportar copia (archivo `freno-backup-AAAA-MM-DD.json`, se puede guardar en Drive) e Importar copia (muestra un resumen y pide confirmación antes de reemplazar). Aviso en el Inicio si pasan más de 14 días sin copia.
- **Inversiones**: cajitas (disponibles siempre) y CDT (bloqueados hasta su vencimiento) con tasa EA, rendimiento diario compuesto que se suma solo a las cajitas (con "Ajustar al banco" para igualar el saldo), lo que recibes al vencer un CDT con la retención del 4 % aparte, aviso en el Inicio 7 días antes del vencimiento, mover saldos entre tu cuenta, cajitas y CDT (no cuenta como gasto ni ingreso) y patrimonio neto.
- **Reporte mensual**: el 1 de cada mes, al abrir la app, se guarda el reporte del mes que terminó (ingresos, gastos por categoría, lo que el freno te evitó, deudas, intereses pagados frente a ganados y patrimonio neto). También hay una vista parcial del mes en curso y se puede compartir en PDF.
- **Tarjeta sin intereses**: en Quiero gastar, al elegir una tarjeta, el interruptor "Sin intereses" hace que el freno muestre solo el valor de las cuotas, sin intereses.
- **Tarjetas**: cada tarjeta tiene su historial de cargos (valor, fecha, cuotas, con o sin interés) y su día de corte y de pago. Con interés, cada cuota se calcula con la tasa mensual de la tarjeta sobre lo que falta de esa compra (cuota fija); sin interés, el valor se reparte en partes iguales. Muestra el próximo cargo estimado (cuotas, intereses y cuota de manejo), los próximos 6 cortes y lo que falta de cada compra. Las compras con tarjeta en Quiero gastar entran solas al historial y suben el saldo. Registrar un pago baja el saldo y cuenta como gasto del mes.
- **Gastos desde avisos del banco**: con "Acceso a notificaciones", Freno lee los avisos de BBVA, Nu y Nequi (y de otros bancos si los activas), arma un borrador con valor, comercio y tarjeta y muestra su propia notificación "¿Registro este gasto?" con Aprobar, Rechazar y Editar. Nada se registra sin aprobación. Los borradores también quedan en "Por revisar" desde el Inicio. Las tarjetas se reconocen por sus 4 últimos dígitos (Freno lo aprende al corregir), las categorías por el comercio, los avisos repetidos (app y SMS) cuentan una vez y un envío entre tus cuentas (por ejemplo, de BBVA a Nequi) se reconoce solo y no se pide como gasto. La plata que te llega ("Te enviaron $50.000") llega como "¿Registro este ingreso?": al aprobarla se anota como ingreso extra en esa cuenta, y si es el salario en BBVA cerca del día de pago, se confirma como el salario del mes con su valor real. Todo pasa en el teléfono. Lógica en `core/Capture.kt`.
- **Personas a cargo y Freno Satélite** (v1.9): Ajustes → Personas a cargo. Agregas a tu mamá con su tope del mes (sus gastos van en la categoría "Gastos de mamá", dentro de tu presupuesto), su tarjeta (la amparada sube el saldo de esa tarjeta) y los 4 últimos dígitos (si a ti también te llega el aviso, no te pide aprobarlo). "Emparejar su celular" muestra un QR con una clave secreta. En su celular, Freno Satélite lee el QR, registra solas sus compras de Nu (sin aprobación), deja anotar gastos a mano (también de otras personas a cargo) y escucha en el wifi de la casa. Tu Freno trae los gastos nuevos al abrirlo y cada ~15 minutos con wifi, cifrados (AES-GCM con la clave del QR), sin repetir ninguno. Sin wifi, ella te manda un archivo cifrado por WhatsApp y lo abres en Personas a cargo → Abrir archivo. En Movimientos sus gastos llevan "👤 Mamá" y les puedes poner comentario. Lógica y protocolo en `core/Satellite.kt`, con pruebas.
- Base de datos v12 con migraciones desde v1: al reinstalar no se pierden los datos.

## Pendiente (Fase 1)

- Rachas con `evaluateDay()`, historial con dona por categoría.
- Fase 2: XP, jefes (las compras con tarjeta suben el saldo), insignias y retos.
