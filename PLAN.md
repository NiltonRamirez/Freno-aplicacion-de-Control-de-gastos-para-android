# Freno: app de control de gastos gamificada

> Plan de proyecto para construir con Claude Code.
> Objetivo: ver el impacto de un gasto **antes** de hacerlo, para que eso frene el gasto, y convertir la salida de deudas y el ahorro en un juego con metas reales.

> **Alcance (aclarado el 2 de diciembre de 2026):** Freno es solo para el control de gastos y la vida financiera. La app de mantenimiento de la moto es un proyecto aparte y no forma parte de Freno en ninguna versión. La "Moto" que aparece abajo es solo el crédito de la moto, como una deuda más.
>
> **Plataforma:** Freno se construye como app nativa de Android (Kotlin + Jetpack Compose + Room) en la carpeta `freno-android/`. Las secciones técnicas de abajo describen la versión PWA original; el README de `freno-android/` explica qué reemplaza a qué. Versión 1 = Fase 1; versión 2 = Fases 2 y 3.

---

## 1. Contexto del usuario

- País y moneda: Colombia, pesos colombianos (COP), sin decimales en pantalla.
- Zona horaria: `America/Bogota`.
- Uso principal: celular. Los datos se guardan **solo en el teléfono**, sin servidor ni cuentas.
- Problema que resuelve: uso impulsivo de tarjetas de crédito. Hoy los compromisos mensuales superan el ingreso.

### Datos iniciales (semilla)

Precargar estos datos en el primer arranque. Todos se pueden editar desde Ajustes.

**Ingreso neto mensual:** 8.100.000

| Deuda | Tipo | Saldo | Pago mensual | Cargo fijo mensual |
|---|---|---|---|---|
| MC Estándar | Tarjeta | 18.300.171 | 4.538.985 | Cuota de manejo 37.030 |
| Visa Oro | Tarjeta | 5.544.720 | 524.665 | Seguro 4.800 |
| MC Clásica (mamá) | Tarjeta | 3.812.322 | 1.523.488 | Cuota de manejo 37.000 |
| Moto | Crédito | 12.120.000 (estimado: 12 × 1.010.000) | 1.010.000 | — |

- La tasa de interés de cada tarjeta es **desconocida por ahora**: el campo queda vacío y se puede editar. Cuando falte, la app muestra "Agrega la tasa de tu extracto" en lugar de inventar un valor.
- El crédito de la moto termina en 12 cuotas desde diciembre de 2026, con fecha final en noviembre de 2027 (editable).

| Gasto fijo | Mensual |
|---|---|
| Arriendo | 500.000 |
| Comida | 600.000 |

**Situación actual calculada:** compromisos por 8.775.968 frente a un ingreso de 8.100.000, es decir, un **déficit de −675.968 al mes**. La app debe manejar este caso desde el primer día (ver "Modo rescate" en la sección 5.3).

**Metas:**
1. Salir del déficit.
2. Pagar las tarjetas.
3. Fondo de emergencia = 3 × ingreso = **24.300.000**.
4. Ahorro en un producto bancario (tipo, tasa y plazo aún por definir; dejarlo configurable).

---

## 2. Stack técnico

| Pieza | Elección | Motivo |
|---|---|---|
| Framework | React 18 + TypeScript + Vite | Rápido de desarrollar y fácil de mantener |
| PWA | `vite-plugin-pwa` (Workbox) | Se instala en la pantalla de inicio y funciona sin internet |
| Almacenamiento | IndexedDB con `Dexie` (+ `dexie-react-hooks`) | Persistencia local robusta y consultas reactivas |
| Estilos | Tailwind CSS | Diseño mobile-first ágil |
| Gráficos | Recharts | Barras y donas sencillas |
| Fechas | `date-fns` + `date-fns-tz` | Cálculos de días restantes en hora de Bogotá |
| Pruebas | Vitest + Testing Library | Los cálculos de dinero **deben** tener pruebas |
| Despliegue | Netlify, Vercel o GitHub Pages (HTTPS) | Una PWA necesita HTTPS para poder instalarse |

Reglas técnicas:
- **Dinero como enteros en pesos** (`number`, sin decimales). Redondear al guardar. Nunca usar floats para acumular.
- Formato de moneda: `new Intl.NumberFormat('es-CO', { style: 'currency', currency: 'COP', maximumFractionDigits: 0 })`.
- Toda la lógica de cálculo va en funciones puras dentro de `src/lib/` y lleva pruebas. Los componentes no calculan.
- La interfaz completa en español (Colombia).
- No se agregan backend, analítica ni librerías de terceros que envíen datos fuera del teléfono.

---

## 3. Estructura de carpetas

```
freno/
├── public/
│   └── icons/                 # íconos PWA 192/512 + maskable
├── src/
│   ├── db/
│   │   ├── schema.ts          # Dexie: tablas y versiones
│   │   └── seed.ts            # datos iniciales de la sección 1
│   ├── lib/
│   │   ├── money.ts           # formato COP, redondeo
│   │   ├── budget.ts          # presupuesto diario, saldo del mes, modo rescate
│   │   ├── impact.ts          # cálculo del freno (días de meta, horas de trabajo, costo con tarjeta)
│   │   ├── debts.ts           # amortización, orden de pago (avalancha / bola de nieve)
│   │   ├── gamification.ts    # XP, niveles, rachas, insignias
│   │   └── backup.ts          # exportar / importar JSON
│   ├── features/
│   │   ├── home/
│   │   ├── spend/             # flujo "Quiero gastar"
│   │   ├── wishlist/          # pausa de 24 h
│   │   ├── debts/
│   │   ├── goals/
│   │   ├── history/
│   │   └── settings/
│   ├── components/            # UI compartida (LifeBar, ProgressBar, Badge, Sheet…)
│   ├── App.tsx
│   └── main.tsx
├── tests/
└── PLAN.md
```

---

## 4. Modelo de datos (Dexie)

```ts
// Todos los montos en pesos enteros. Fechas en ISO (string) en hora de Bogotá.

interface Settings {
  id: 'main';
  monthlyIncome: number;            // 8100000
  payday: number;                   // día del mes en que llega el sueldo (por defecto 1)
  hoursWorkedPerMonth: number;      // para "esto cuesta X horas de trabajo" (por defecto 192)
  savingsProduct?: {
    name: string;                   // ej. "CDT", "Cuenta de ahorro"
    rateEA?: number;                // tasa efectiva anual, ej. 0.10
    minAmount?: number;
    termMonths?: number;
  };
  onboardingDone: boolean;
  createdAt: string;
}

interface Category {
  id: string;
  name: string;                     // Comida, Arriendo, Transporte, Gustos, Hormiga…
  icon: string;                     // emoji
  kind: 'fijo' | 'variable';
  monthlyBudget: number;
  archived: boolean;
}

type PaymentMethod =
  | { type: 'efectivo' }
  | { type: 'debito' }
  | { type: 'tarjeta'; debtId: string; installments: number };

interface Expense {
  id: string;
  amount: number;
  categoryId: string;
  method: PaymentMethod;
  note?: string;
  date: string;
  status: 'confirmado' | 'pausado' | 'descartado';
  pausedUntil?: string;             // createdAt + 24 h si se pausó
  createdAt: string;
}

interface Debt {
  id: string;
  name: string;
  kind: 'tarjeta' | 'credito';
  balance: number;                  // saldo actual (se actualiza con pagos y compras)
  initialBalance: number;           // para la barra de vida del "jefe"
  monthlyPayment: number;
  monthlyFees: number;              // cuota de manejo + seguro
  rateEM?: number;                  // tasa efectiva mensual (opcional hasta tener el extracto)
  endDate?: string;                 // créditos con plazo fijo
  isMom?: boolean;                  // marca la tarjeta de la mamá
}

interface DebtPayment {
  id: string;
  debtId: string;
  amount: number;
  date: string;
  extra: boolean;                   // abono extra por encima de la cuota
}

interface Goal {
  id: 'emergencia' | 'producto';
  name: string;
  target: number;                   // emergencia = 3 × ingreso
  saved: number;
  monthlyPlan: number;              // aporte mensual planeado
}

interface GoalContribution { id: string; goalId: string; amount: number; date: string; }

interface GameState {
  id: 'main';
  xp: number;
  streakBudgetDays: number;         // días seguidos dentro del presupuesto
  bestStreakBudget: number;
  streakNoCardDays: number;         // días seguidos sin usar tarjeta
  bestStreakNoCard: number;
  lastEvaluatedDate: string;        // último día cerrado por evaluateDay()
  badges: { id: string; unlockedAt: string }[];
  weeklyChallenge?: { id: string; weekStart: string; progress: number; done: boolean };
}
```

Las fechas de vencimiento de la versión de Dexie van en `schema.ts`. Cada cambio de esquema sube la versión con su migración.

---

## 5. Lógica central (`src/lib/`)

### 5.1 Presupuesto del mes (`budget.ts`)

```
compromisosFijos   = Σ gastos fijos (categorías kind='fijo')
pagosDeuda         = Σ (debt.monthlyPayment + debt.monthlyFees)
ahorroPlaneado     = Σ goal.monthlyPlan
libreMes           = ingreso − compromisosFijos − pagosDeuda − ahorroPlaneado
gastadoVariable    = Σ gastos confirmados del mes en categorías variables
restanteMes        = libreMes − gastadoVariable
diasRestantes      = días desde hoy hasta el fin del mes, incluido hoy (hora de Bogotá)
presupuestoDiario  = max(0, floor(restanteMes / diasRestantes))   // se recalcula cada día
```

El presupuesto diario es **dinámico**: si un día gastas menos, el sobrante se reparte en los días que quedan, y si gastas más, se reduce.

### 5.2 Barra de vida diaria

- Al empezar el día, `vida = presupuestoDiario`.
- Cada gasto variable confirmado hoy la reduce.
- Colores: verde > 50 %, amarillo 20–50 %, rojo < 20 %, y gris con el texto "En rojo" si baja de 0.

### 5.3 Modo rescate (déficit)

Si `libreMes < 0`, como pasa hoy con −675.968:
- Pantalla de inicio con banner rojo: "Tus compromisos superan tu ingreso en $ 675.968".
- Presupuesto diario en $ 0 y **todo gasto variable** pasa por el freno con advertencia fuerte.
- Tarjeta de "Plan de salida" con acciones sugeridas (configurables y marcables como hechas):
  - Revisar si los pagos de las tarjetas son el mínimo o un monto elegido.
  - Agregar las tasas de interés desde los extractos.
  - Hablar con la mamá sobre la tarjeta MC Clásica.
  - Usar la prima de diciembre como abono extra.
  - Mostrar la fecha en que termina la moto: "En noviembre de 2027 se liberan $ 1.010.000/mes".
- Salir del modo rescate desbloquea la insignia **"A flote"** y el Nivel 2.

### 5.4 El freno: impacto antes de gastar (`impact.ts`)

Entrada: `monto`, `categoría`, `método de pago`. Salida (todo en lenguaje humano):

| Métrica | Fórmula | Texto de ejemplo |
|---|---|---|
| Vida del día | `vidaHoy − monto` | "Te quedarían $ 12.000 hoy" / "Quedas $ 30.000 en rojo" |
| Restante del mes | `restanteMes − monto` | "Te quedarían $ 210.000 para 18 días" |
| Horas de trabajo | `monto / (ingreso / horasMes)` | "Esto son 2,4 horas de tu trabajo" |
| Días de comida | `monto / (presupuestoComida / 30)` | "Equivale a 3 días de mercado" |
| Retraso de meta | `monto / (aporteMensualActivo / 30)` días | "Retrasa tu fondo de emergencia 4 días" |
| Costo real con tarjeta | cuota = `P·i / (1 − (1+i)^−n)`; total = `cuota·n` | "Con intereses pagarías $ 186.000 en total (+$ 36.000)" |

Reglas:
- Si la tarjeta no tiene tasa, mostrar "Agrega la tasa de tu extracto para ver el costo real" en vez de un número.
- Si `aporteMensualActivo` es 0 (modo rescate), sustituir "retraso de meta" por "Aumenta tu déficit del mes a $ X".
- `aporteMensualActivo` es el aporte de la meta activa del nivel actual (abono extra a deuda, fondo de emergencia o producto bancario).
- Mostrar como máximo **3 métricas** a la vez, priorizando las que más pesan, para no saturar.

Botones del freno:
1. **Confirmar gasto** (secundario, pide un toque más: "¿Seguro?").
2. **Pausar 24 h** (primario y más visible): lo manda a la lista de deseos.
3. **No lo compro**: suma XP y lo registra como "ahorro evitado".

### 5.5 Lista de deseos con pausa de 24 h

- Cada ítem pausado muestra una cuenta regresiva.
- Al abrir la app después de 24 h, la app pregunta: "¿Todavía lo quieres?" y ofrece **Comprar** (vuelve a pasar por el freno) o **Ya no**.
- "Ya no" suma XP y se acumula en el contador **"Dinero que no gastaste"**, visible en el inicio.
- Notificaciones push: opcionales en la Fase 3, porque en iPhone solo funcionan si la PWA está instalada (iOS 16.4 o superior). La Fase 1 resuelve todo al abrir la app.

### 5.6 Deudas (`debts.ts`)

- Al registrar un gasto con tarjeta, **aumentar** `debt.balance` (la barra del jefe sube y se nota).
- Al registrar un pago, disminuir el saldo.
- Estrategia de pago configurable:
  - **Avalancha** (recomendada, se ahorra más interés): el abono extra va a la tarjeta de mayor tasa.
  - **Bola de nieve**: el abono extra va al saldo más pequeño (motiva más rápido).
  - Sin tasas cargadas, usar bola de nieve por defecto y avisarlo.
- Proyección por deuda: meses estimados para saldarla con la cuota actual (solo si hay tasa).

### 5.7 Metas

- Fondo de emergencia: `target = 3 × ingreso`. Se recalcula si cambia el ingreso, preguntando primero.
- Producto bancario: proyección con interés compuesto mensual, `tasaEM = (1 + EA)^(1/12) − 1`, y una gráfica de "cuánto tendrás en 6, 12 y 24 meses".
- Orden de las metas según el nivel (ver 6.2). Solo una meta está "activa" a la vez para el cálculo del freno.

---

## 6. Gamificación (`gamification.ts`)

### 6.1 XP

| Acción | XP |
|---|---|
| Registrar un gasto (cualquiera) | +2 |
| Día cerrado dentro del presupuesto | +10 |
| Día sin usar tarjeta | +5 |
| Pausar un gasto | +5 |
| Descartar un gasto pausado ("Ya no") | +15 |
| "No lo compro" en el freno | +10 |
| Abono extra a deuda | +1 por cada $ 10.000 |
| Aporte a meta de ahorro | +1 por cada $ 10.000 |
| Reto semanal completado | +50 |

**Nunca se quita XP.** Un mal día corta la racha, pero no borra el progreso, para que la app no se abandone por frustración.

### 6.2 Niveles ligados a metas reales

| Nivel | Nombre | Se completa cuando |
|---|---|---|
| 1 | Rescate | `libreMes ≥ 0` durante un mes completo |
| 2 | Cazador de jefes | Las tres tarjetas en saldo 0 (cada tarjeta es un jefe) |
| 3 | Escudo | Fondo de emergencia = 24.300.000 |
| 4 | Constructor | Primer aporte al producto bancario, y luego metas por hitos |

El XP muestra rangos cosméticos dentro de cada nivel (por ejemplo, "Rescate · Rango 3"). Los niveles **solo** avanzan con dinero real.

### 6.3 Jefes (deudas)

- Cada tarjeta es un jefe con barra de vida = `balance / initialBalance`.
- Cada pago muestra una animación de "golpe" con el monto.
- Usar la tarjeta para comprar **le da vida al jefe** (animación inversa y un mensaje como "La MC Estándar se curó $ 80.000").
- Derrotar un jefe desbloquea una insignia con el nombre de la tarjeta.

### 6.4 Rachas

- `streakBudgetDays`: días seguidos con `gastoDelDía ≤ presupuestoDiario`.
- `streakNoCardDays`: días seguidos sin gastos con método `tarjeta`.
- `evaluateDay()` cierra los días pendientes al abrir la app, de forma idempotente, usando `lastEvaluatedDate`.

### 6.5 Insignias (primer lote)

- **Primer paso**: primer gasto registrado.
- **Pausa sabia**: primer gasto descartado tras la pausa.
- **Semana limpia**: 7 días seguidos dentro del presupuesto.
- **Sin plástico**: 7 días sin tarjeta, con variantes de 30 y 90.
- **A flote**: salir del modo rescate.
- **Jefe derrotado: [nombre]**: una por tarjeta saldada.
- **Libre de la moto**: crédito de la moto pagado.
- **Escudo 25 / 50 / 75 / 100 %**: hitos del fondo de emergencia.
- **Ahorro evitado 100 mil / 1 M**: según el contador de dinero no gastado.

### 6.6 Retos semanales

Rotan desde una lista fija, uno por semana (de lunes a domingo):
- "Gasta menos de $ X en Comida esta semana."
- "0 gastos en la categoría Hormiga por 3 días."
- "Pausa al menos 2 compras."
- "5 días sin tarjeta."

### 6.7 Recompensa planeada

Una categoría **"Gusto del mes"** con monto fijo que se **desbloquea** al cumplir el mes dentro del presupuesto. Gastarla no pasa por el freno ni rompe rachas. Así el plan no se siente solo como castigo.

---

## 7. Pantallas

1. **Inicio**
   - Barra de vida del día (grande) y presupuesto diario.
   - Restante del mes y días que faltan.
   - Rachas (presupuesto y sin tarjeta).
   - Nivel, rango y barra de XP.
   - Contador de "Dinero que no gastaste".
   - Banner del modo rescate, si aplica.
   - Botón flotante grande: **"Quiero gastar"**.
2. **Quiero gastar** (hoja inferior)
   - Teclado numérico grande, selector de categoría y método de pago (efectivo, débito o cada tarjeta).
   - Panel de impacto del freno (5.4) que se actualiza en vivo al escribir el monto.
   - Botones: Pausar 24 h / No lo compro / Confirmar.
3. **Lista de deseos**: ítems pausados con cuenta regresiva y decisiones pendientes.
4. **Deudas (jefes)**: tarjeta por deuda con barra de vida, saldo, tasa, cuota y cargos; botón "Registrar pago"; selector de estrategia.
5. **Metas**: fondo de emergencia, producto bancario y proyecciones.
6. **Historial**: lista por día, filtros, dona por categoría y barras por semana.
7. **Logros**: insignias desbloqueadas y bloqueadas (en silueta), además del reto de la semana.
8. **Ajustes**: ingreso, categorías y presupuestos, deudas, producto bancario, horas de trabajo, exportar e importar copia, y borrar todo (con doble confirmación).

Navegación: barra inferior con **Inicio · Deudas · Metas · Historial · Más** (Más contiene Lista de deseos, Logros y Ajustes).

### Principios de diseño

- Mobile-first: probar en un viewport de 360–390 px.
- Botones y áreas táctiles de 44 px o más.
- Los números grandes y claros son la estrella de la interfaz.
- El rojo se reserva para el déficit y el sobregasto, no se usa como decoración.
- Modo oscuro según la preferencia del sistema.
- Animaciones cortas (≤ 300 ms) y que respeten `prefers-reduced-motion`.

---

## 8. Copia de seguridad

- **Exportar**: descarga un archivo `freno-backup-AAAA-MM-DD.json` con todas las tablas y la versión del esquema.
- **Importar**: valida la versión y la forma de los datos, muestra un resumen ("312 gastos, 4 deudas…") y reemplaza todo solo tras confirmar.
- Recordatorio en el inicio si pasaron más de 14 días sin exportar, porque borrar los datos del navegador elimina todo.

---

## 9. Fases de desarrollo

### Fase 1: MVP usable (prioridad)

- [ ] Proyecto Vite + React + TS + Tailwind + PWA (manifest, íconos, service worker, funciona sin internet).
- [ ] Esquema Dexie y semilla con los datos de la sección 1.
- [ ] `money.ts`, `budget.ts` e `impact.ts` con pruebas.
- [ ] Inicio: barra de vida, restante del mes, modo rescate.
- [ ] Flujo "Quiero gastar" con el freno (las tres métricas principales).
- [ ] Lista de deseos con pausa de 24 h.
- [ ] Rachas básicas (presupuesto y sin tarjeta) con `evaluateDay()`.
- [ ] Historial con dona por categoría.
- [ ] Ajustes: ingreso, categorías, presupuestos.
- [ ] Exportar e importar copia.

**Criterios de aceptación**
- Se instala en Android (Chrome) y iPhone (Safari → "Agregar a inicio") y abre sin conexión.
- Con la semilla, el inicio muestra el déficit de $ 675.968 y el modo rescate.
- Un gasto de $ 50.000 en el freno muestra en vivo vida del día, horas de trabajo y equivalencia en comida.
- Pausar un gasto lo saca del presupuesto hasta que se confirme.
- Los datos persisten al cerrar y abrir la app.
- `npm test` pasa todas las pruebas de `src/lib/`.

### Fase 2: El juego

- [ ] `debts.ts`: pagos, compras con tarjeta que suben el saldo, estrategias avalancha y bola de nieve.
- [ ] Pantalla de jefes con animaciones de golpe y curación.
- [ ] XP, niveles y rangos.
- [ ] Insignias y pantalla de logros.
- [ ] Retos semanales.
- [ ] Recompensa "Gusto del mes".
- [ ] Contador de "Dinero que no gastaste".

**Criterios de aceptación**
- Registrar un pago de $ 500.000 a la Visa Oro baja su barra de vida y suma XP.
- Comprar con la MC Estándar sube su saldo y muestra el mensaje de curación.
- Las rachas y el XP no se duplican al abrir la app varias veces el mismo día.

### Fase 3: Datos reales y proyecciones

- [ ] Tasas por tarjeta, costo real con intereses en el freno y meses para saldar cada deuda.
- [ ] Metas: fondo de emergencia y producto bancario con proyección de interés compuesto.
- [ ] Gráfica de "fecha estimada de libertad de deudas".
- [ ] Registro de ingresos extra (prima) con sugerencia de a dónde enviarlos según la estrategia.
- [ ] Importar movimientos desde CSV del extracto (mapeo manual de columnas).
- [ ] Notificaciones opcionales: fin de la pausa de 24 h y recordatorio diario.

### Versión 2: cuentas unificadas y dashboard (acordado el 8 de diciembre de 2026)

Toda la plata pasa por cuentas con partida doble: cada movimiento es un asiento cuyas líneas suman cero, y el saldo de cada cuenta se calcula sumando sus movimientos. En pantalla se usa lenguaje simple ("sale de BBVA, entra a Comida"), no jerga contable. Lógica en `core/Ledger.kt`.

- **Cuentas de Nilton al corte (8 de diciembre de 2026):** BBVA Nómina 224.729, Nequi 164.134, Nu 0 (distinta de la cajita Nu).
- **4x1000:** solo Nu lo cobra; BBVA y Nequi están exentas.
- **Salario:** valor base de 8.100.000 que se confirma o corrige cada mes antes de aplicarlo (es variable). Llega a BBVA Nómina el día 1 de cada mes.
- **Débitos automáticos:** ninguno. Nilton los desactivó; cada pago de tarjeta o crédito lo registra él desde la cuenta que elija.
- **Tarjetas:** la compra completa sube la deuda el día de la compra; intereses y cuota de manejo los registra Nilton desde el extracto como gasto financiero. Las cuentas de ahorro no cobran intereses ni cuota de manejo.
- **MC Clásica (mamá):** la deuda es de Nilton; el nombre solo indica de quién es el plástico.
- **Efectivo:** cuenta "Efectivo" que arranca en 0.
- **Historial:** se arranca desde los saldos iniciales al corte, sin reconstruir meses anteriores. Los gastos viejos en efectivo o débito quedan sin cuenta.

- [x] Fase 1: núcleo contable en `core` (cuentas, asientos, saldos, patrimonio, 4x1000, conciliación, migración) con pruebas.
- [x] Fase 2: tablas de Room, migración con los saldos iniciales y copia de seguridad en formato 5.
- [x] Fase 3: cada gasto, pago, ingreso y transferencia pide su cuenta; salario con valor editable el día de pago.
- [x] Fase 4: dashboard con patrimonio neto, saldo por cuenta, evolución y gastos por categoría.
- [ ] Fase 5: conciliar con el saldo real del banco o del extracto.

### Gastos desde las notificaciones del banco (acordado el 13 de diciembre de 2026)

Freno lee los avisos de compra con `NotificationListenerService`, saca valor, comercio y tarjeta, y crea un **borrador**. Muestra su propia notificación con Aprobar / Rechazar / Editar; nada se registra sin aprobación. Todo es local. Lógica en `core/Capture.kt`.

- **Fuentes que avisan a Nilton:** BBVA (cuenta de nómina, MC Estándar y Visa Oro), Nu (cuenta y tarjeta de crédito) y Nequi. La MC Clásica no genera avisos. Otros bancos y "Otras apps" quedan apagados y se pueden activar en Ajustes.
- **Un lector por banco + uno genérico:** cada banco puede tener patrones propios (por ejemplo, el envío con llave de BBVA); si no coinciden, el lector genérico busca el monto en pesos, el comercio y los 4 últimos dígitos. Descarta códigos, compras rechazadas, retiros, pagos a tus tarjetas y publicidad.
- **Tarjetas:** se distinguen por sus 4 últimos dígitos (asociables en Ajustes y aprendidos al corregir). Sin tarjeta conocida se usa el método por defecto de la fuente (débito si no se eligió).
- **Traspasos entre tus cuentas:** un envío y una llegada del mismo valor en dos fuentes, con menos de 10 minutos de diferencia, no son gasto (por ejemplo, BBVA → Nequi).
- **Ingresos:** la plata que llega a BBVA, Nu o Nequi se pide como "¿Registro este ingreso?". Al aprobarla es un ingreso extra en esa cuenta. Si llega a la cuenta del salario hasta 3 días antes o después del día de pago, es al menos la mitad del valor base y ese mes no se ha registrado, se confirma como el salario del mes con el valor real (no como ingreso extra).
- **Repetidos:** el mismo valor en 10 minutos, sin tarjeta ni comercio distintos, cuenta una vez (app y SMS).
- Los borradores no van en la copia de seguridad; los ya decididos se borran a los 30 días.

- [x] Infraestructura común, lector genérico, bandeja "Por revisar", ajustes por fuente y tarjetas por 4 dígitos.
- [x] BBVA: envío con llave. Nequi: plata recibida.
- [ ] Patrones de compra con tarjeta de BBVA y Nu, y pago en comercio con Nequi, con avisos reales de Nilton.

---

## 10. Pruebas mínimas obligatorias

- `budget.ts`: presupuesto diario el primer día, a mitad y el último día del mes; mes con déficit; cambio de mes a las 00:00 de Bogotá.
- `impact.ts`: cada métrica con y sin tasa de tarjeta; aporte mensual en 0; monto mayor que lo restante.
- `debts.ts`: cuota francesa con tasas conocidas; deuda saldada; orden de avalancha y de bola de nieve.
- `gamification.ts`: `evaluateDay()` idempotente; rachas tras días sin abrir la app; desbloqueo de insignias.
- `backup.ts`: exportar e importar ida y vuelta sin pérdida de datos.

---

## 11. Instrucciones para Claude Code

Pega esto como primer mensaje en Claude Code, dentro de una carpeta vacía que contenga este archivo:

```
Lee PLAN.md completo. Vamos a construir la Fase 1.
1. Propón la lista de dependencias exactas antes de instalarlas.
2. Crea primero src/lib (money, budget, impact) con sus pruebas y córrelas.
3. Luego el esquema Dexie y la semilla.
4. Después las pantallas, empezando por Inicio y "Quiero gastar".
5. Al terminar, verifica cada criterio de aceptación de la Fase 1 y dime cómo
   probarla en mi celular (despliegue en Netlify o Vercel).
Toda la interfaz en español de Colombia y los montos en pesos enteros.
```

Reglas de trabajo para Claude Code:
- Trabajar por fases. No adelantar la Fase 2 hasta cerrar los criterios de la Fase 1.
- La lógica de dinero solo vive en `src/lib/` y siempre con pruebas.
- Si un dato del usuario falta (tasas, producto bancario), dejar el campo editable y un mensaje en la interfaz. Nunca inventar valores.
- Hacer commits pequeños con mensajes en español.

---

## 12. Pendientes del usuario

- [ ] Tasas de interés de las tres tarjetas (desde los extractos).
- [ ] Confirmar si los pagos de las tarjetas son el mínimo o un monto elegido.
- [ ] Confirmar si la cuota de manejo y el seguro ya están incluidos en el pago mensual.
- [ ] Saldo real del crédito de la moto.
- [ ] Gastos que faltan: servicios, internet, celular, transporte, salud y gustos.
- [ ] Prima u otros ingresos extra.
- [ ] Producto bancario: tipo, tasa E.A., monto mínimo y plazo.
- [ ] Acuerdo con la mamá sobre la tarjeta MC Clásica.
