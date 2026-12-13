// VoltWatch dashboard: polls the API every 5 s. Plain JS, no framework.
const API = "/api/v1";
const POLL_MS = 5000;
const SVG_NS = "http://www.w3.org/2000/svg";

// What each device type is, shown in the detail panel
const ABOUT = {
    BATTERY: "Battery pack (12 V nominal, e.g. lead-acid or LiFePO4). Voltage tracks state of charge: " +
        "below the minimum means deep discharge, above the maximum means overcharge. " +
        "Heat above the limit points to a failing cell or thermal runaway risk.",
    SOLAR_INVERTER: "Solar inverter that turns DC from the panels into 230 V AC. Output voltage outside the safe band " +
        "means a grid or output-stage fault; overheating usually means a blocked fan or overload.",
    SENSOR_NODE: "Low-power IoT sensor node running on a 3.7 V Li-ion cell. Voltage near the minimum means the cell " +
        "needs replacing; a silent node usually has a dead cell or a lost radio link."
};

const TYPE_NAMES = { BATTERY: "Battery", SOLAR_INVERTER: "Solar inverter", SENSOR_NODE: "Sensor node" };

// How each device type is drawn. Probe names follow LTspice syntax: V(net), I(part), T(...).
// The INA219 shunt and the DS18B20 are the real sensors (see firmware/README.md).
const CIRCUITS = {
    BATTERY: {
        source: "battery", sourceRef: "BT1", sourceValue: "12 V", sourceName: "battery",
        load: "resistor", loadRef: "RL", loadValue: "LOAD", loadX: 420,
        vNet: "bat", vMode: "DC V", tNet: "cell", tOn: "source"
    },
    SOLAR_INVERTER: {
        source: "pv", sourceRef: "PV1", sourceValue: "PANEL", sourceName: "solar panel",
        load: "block", loadRef: "U4", loadValue: "DC/AC", loadX: 400, acOut: true,
        vNet: "out", vMode: "AC V", tNet: "inv", tOn: "load"
    },
    SENSOR_NODE: {
        source: "battery", sourceRef: "BT1", sourceValue: "3.7 V", sourceName: "Li-ion cell",
        load: "block", loadRef: "U1", loadValue: "ESP32", loadX: 380,
        vNet: "cell", vMode: "DC V", tNet: "cell", tOn: "source"
    }
};

// Every status gets a word and an icon, so colour is never the only signal
const STATUS = {
    OK: { label: "OK", icon: "ok" },
    WARNING: { label: "Warning", icon: "warn" },
    OFFLINE: { label: "Offline", icon: "offline" },
    OPEN: { label: "Open", icon: "bell" },
    ACKNOWLEDGED: { label: "Acknowledged", icon: "check" }
};

// SVG path data for the small line icons (24x24 grid)
const ICONS = {
    ok: "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z M8 12l3 3 5-6",
    check: "M5 12l5 5 9-10",
    warn: "M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z M12 9v4 M12 17h.01",
    offline: "M12 2v9 M18.4 6.6a9 9 0 1 1-12.8 0",
    bell: "M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9 M10.3 21a1.9 1.9 0 0 0 3.4 0",
    chip: "M5 5h14v14H5Z M9 9h6v6H9Z M9 2v3 M15 2v3 M9 19v3 M15 19v3 M19 9h3 M19 15h3 M2 9h3 M2 15h3",
    clock: "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z M12 6v6l4 2",
    sun: "M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z M12 2v2 M12 20v2 M4.9 4.9l1.4 1.4 M17.7 17.7l1.4 1.4 M2 12h2 M20 12h2 M4.9 19.1l1.4-1.4 M17.7 6.3l1.4-1.4",
    moon: "M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8Z"
};

let devices = [];
let alerts = [];
let selectedId = null;
let chart = null;
let schematic = null; // the drawn circuit of the selected device, kept so polls only update text

async function getJson(url) {
    const res = await fetch(url);
    if (!res.ok) throw new Error(url + " -> " + res.status);
    return res.json();
}

// Builds an element with text content (never innerHTML, so device names can't inject HTML)
function el(tag, className, text) {
    const e = document.createElement(tag);
    if (className) e.className = className;
    if (text !== undefined) e.textContent = text;
    return e;
}

function svgEl(tag, attrs, text) {
    const e = document.createElementNS(SVG_NS, tag);
    for (const k in attrs) e.setAttribute(k, attrs[k]);
    if (text !== undefined) e.textContent = text;
    return e;
}

function icon(name) {
    const svg = svgEl("svg", { viewBox: "0 0 24 24", class: "icon", "aria-hidden": "true" });
    svg.append(svgEl("path", { d: ICONS[name] }));
    return svg;
}

function pill(status) {
    const s = STATUS[status] || { label: status, icon: "warn" };
    const p = el("span", "pill " + status);
    p.append(icon(s.icon), el("span", null, s.label));
    return p;
}

// "45 s", "3 min", "2 h", "4 d"
function age(iso) {
    const sec = Math.max(0, Math.round((Date.now() - new Date(iso)) / 1000));
    if (sec < 60) return sec + " s";
    if (sec < 3600) return Math.round(sec / 60) + " min";
    if (sec < 86400) return Math.round(sec / 3600) + " h";
    return Math.round(sec / 86400) + " d";
}

function timeAgo(iso) {
    return iso ? age(iso) + " ago" : "never";
}

// Last-seen is the most useful thing to know about real hardware, so it gets its own line
function seenLine(d) {
    const offline = d.status === "OFFLINE";
    let text = "seen " + timeAgo(d.lastSeenAt);
    if (offline) text = d.lastSeenAt ? "no data for " + age(d.lastSeenAt) : "never reported";
    const line = el("span", offline ? "seen stale" : "seen");
    line.append(icon("clock"), el("span", null, text));
    return line;
}

const fmt = (n, digits = 2) => Number.isFinite(n) ? n.toFixed(digits) : "–";
const typeName = t => TYPE_NAMES[t] || t.replace("_", " ");
// Schematic-style reference designator, U1, U2 ... from the database id
const designator = d => "U" + d.id;

// Re-rendering replaces the buttons, which drops keyboard focus to <body> every poll.
// Buttons carry a data-key; after rendering, focus goes back to the same one.
function keepFocus(render) {
    const key = document.activeElement.dataset.key;
    render();
    if (key) document.querySelector(`[data-key="${key}"]`)?.focus();
}

function renderSummary() {
    const count = s => devices.filter(d => d.status === s).length;
    const open = alerts.filter(a => a.status === "OPEN").length;
    const cells = [
        ["Devices", devices.length, "total", "chip"],
        ["OK", count("OK"), "OK", "ok"],
        ["Warning", count("WARNING"), "WARNING", "warn"],
        ["Offline", count("OFFLINE"), "OFFLINE", "offline"],
        ["Open alerts", open, "OPEN", "bell"]
    ];
    document.getElementById("summary").replaceChildren(...cells.map(([label, value, cls, ic]) => {
        const alerting = value > 0 && cls !== "total" && cls !== "OK";
        const cell = el("div", "tile " + cls + (alerting ? " alerting" : ""));
        const l = el("span", "label");
        l.append(icon(ic), el("span", null, label));
        cell.append(l, el("span", "value", String(value)));
        return cell;
    }));
}

function renderDevices() {
    const openByDevice = {};
    for (const a of alerts) if (a.status === "OPEN") openByDevice[a.deviceId] = (openByDevice[a.deviceId] || 0) + 1;

    const list = document.getElementById("devices");
    list.replaceChildren();
    if (!devices.length) list.append(el("p", "empty", "No devices yet. A device appears here after it sends its first reading."));
    for (const d of devices) {
        const row = el("button", "device-row " + d.status);
        row.type = "button";
        row.dataset.key = "dev-" + d.id;
        row.setAttribute("aria-pressed", String(d.id === selectedId));
        const open = openByDevice[d.id] || 0;

        const meta = el("span", "row-meta");
        meta.append(el("span", "type", typeName(d.type)), seenLine(d));
        if (open) meta.append(el("span", "open-count", open + " open alert" + (open > 1 ? "s" : "")));
        row.append(el("span", "ref", designator(d)), el("span", "name", d.name), pill(d.status), meta);

        row.addEventListener("click", () => {
            selectedId = d.id;
            keepFocus(renderDevices);
            loadDetail();
            // on phones the panel is far below the list, so bring it into view
            const panel = document.getElementById("detail-panel");
            if (panel.getBoundingClientRect().top > window.innerHeight) {
                const smooth = !matchMedia("(prefers-reduced-motion: reduce)").matches;
                panel.scrollIntoView({ behavior: smooth ? "smooth" : "auto" });
            }
        });
        list.append(row);
    }
}

/* ---------- Schematic ----------
   Fixed layout in a 556 x 285 viewBox: source on the left, INA219 shunt on the top rail,
   load on the right, ground on the bottom rail. The SVG scales with the page width. */
const TOP = 70, BOT = 226, MID = 148, SRC_X = 90, SHUNT_X = 245;

function wire(g, points, cls = "wire") {
    g.append(svgEl("polyline", { points: points.map(p => p.join(",")).join(" "), class: cls }));
}

function label(g, x, y, text, cls, anchor = "middle") {
    const t = svgEl("text", { x, y, class: cls, "text-anchor": anchor }, text);
    g.append(t);
    return t;
}

function drawBattery(g, x, c) {
    wire(g, [[x, TOP], [x, MID - 16]]);
    wire(g, [[x, MID + 16], [x, BOT]]);
    // two cells: long plate is +, short thick plate is -
    for (const y of [MID - 16, MID + 4]) g.append(svgEl("line", { x1: x - 22, y1: y, x2: x + 22, y2: y, class: "sym" }));
    for (const y of [MID - 4, MID + 16]) g.append(svgEl("line", { x1: x - 11, y1: y, x2: x + 11, y2: y, class: "sym plate" }));
    label(g, x + 28, MID - 12, "+", "pin-mark", "start");
    label(g, x + 28, MID + 26, "−", "pin-mark", "start");
    label(g, x - 28, MID - 2, c.sourceRef, "ref", "end");
    label(g, x - 28, MID + 16, c.sourceValue, "val", "end");
}

function drawPV(g, x, c) {
    wire(g, [[x, TOP], [x, MID - 28]]);
    wire(g, [[x, MID + 28], [x, BOT]]);
    g.append(svgEl("circle", { cx: x, cy: MID, r: 28, class: "sym body" }));
    g.append(svgEl("line", { x1: x - 14, y1: MID - 4, x2: x + 14, y2: MID - 4, class: "sym" }));
    g.append(svgEl("line", { x1: x - 7, y1: MID + 5, x2: x + 7, y2: MID + 5, class: "sym plate" }));
    // incoming light
    for (const dy of [-34, -22]) {
        g.append(svgEl("path", { d: `M${x - 58} ${MID + dy - 16} l18 12 m-7 0 l7 0 l-2 -7`, class: "sym thin" }));
    }
    label(g, x + 36, MID - 2, c.sourceRef, "ref", "start");
    label(g, x + 36, MID + 16, c.sourceValue, "val", "start");
}

function drawShunt(g) {
    const x = SHUNT_X;
    g.append(svgEl("rect", { x: x - 28, y: TOP - 9, width: 56, height: 18, class: "sym body" }));
    // the INA219 senses the drop across the shunt through two taps
    g.append(svgEl("rect", { x: x - 62, y: 6, width: 124, height: 36, class: "sym body ic" }));
    for (const dx of [-40, 40]) {
        wire(g, [[x + dx, TOP], [x + dx, 42]], "wire tap");
        g.append(svgEl("circle", { cx: x + dx, cy: TOP, r: 3.5, class: "junction" }));
    }
    label(g, x, 23, "U2 INA219", "ic-name");
    label(g, x - 40, 37, "VIN+", "pin-name");
    label(g, x + 40, 37, "VIN−", "pin-name");
    label(g, x, TOP + 27, "R_shunt 0R1", "val");
}

function drawLoadResistor(g, x, c) {
    g.append(svgEl("rect", { x: x - 9, y: MID - 30, width: 18, height: 60, class: "sym body" }));
    label(g, x + 20, MID - 2, c.loadRef, "ref", "start");
    label(g, x + 20, MID + 16, c.loadValue, "val", "start");
}

function drawBlock(g, x, c) {
    g.append(svgEl("rect", { x: x - 44, y: MID - 38, width: 88, height: 76, class: "sym body" }));
    label(g, x, MID - 4, c.loadRef, "ref");
    label(g, x, MID + 16, c.loadValue, "val");
    if (c.acOut) {
        wire(g, [[x + 44, MID], [x + 84, MID]]);
        // KiCad-style global label flag
        g.append(svgEl("path", { d: `M${x + 84} ${MID} l10 -11 h68 v22 h-68 Z`, class: "sym flag" }));
        label(g, x + 128, MID + 5, "AC_OUT", "flag-text");
    }
}

function drawGround(g) {
    const x = SHUNT_X;
    g.append(svgEl("circle", { cx: x, cy: BOT, r: 3.5, class: "junction" }));
    wire(g, [[x, BOT], [x, BOT + 14]]);
    [[14, 0], [9, 5], [4, 10]].forEach(([w, dy]) =>
        g.append(svgEl("line", { x1: x - w, y1: BOT + 14 + dy, x2: x + w, y2: BOT + 14 + dy, class: "sym gnd" })));
}

// DS18B20 drawn as a thermistor; the dashed line is the thermal coupling to the part it is taped to
function drawSensor(g, x, targetX) {
    const group = svgEl("g", { class: "sensor" });
    group.append(svgEl("line", { x1: Math.min(x, targetX) + (x < targetX ? 9 : 0), y1: MID, x2: Math.max(x, targetX) - (x > targetX ? 9 : 0), y2: MID, class: "coupling" }));
    group.append(svgEl("rect", { x: x - 8, y: MID - 20, width: 16, height: 40, class: "sym body" }));
    group.append(svgEl("path", { d: `M${x - 16} ${MID + 22} h6 l20 -44`, class: "sym thin" }));
    label(group, x, MID + 38, "U3 DS18B20", "val");
    g.append(group);
    return group;
}

// Little arrowheads for the current direction; only shown when animation is turned off
function drawArrows(g, loadX) {
    const arrows = svgEl("g", { class: "arrows" });
    const spots = [[SRC_X, TOP + 22, -90], [150, TOP, 0], [loadX, TOP + 20, 90], [(SHUNT_X + loadX) / 2, BOT, 180]];
    for (const [x, y, deg] of spots) {
        const holder = svgEl("g", { transform: `translate(${x} ${y}) rotate(${deg})` });
        holder.append(svgEl("path", { d: "M-6 -5 L5 0 L-6 5 Z", class: "arrow" }));
        arrows.append(holder);
    }
    g.append(arrows);
}

function buildSchematic(d) {
    const c = CIRCUITS[d.type] || CIRCUITS.BATTERY;
    const lx = c.loadX;
    const svg = svgEl("svg", { viewBox: "12 0 556 285", role: "img", class: "schematic" });
    const g = svgEl("g", {});
    svg.append(g);

    // the main loop: + terminal, shunt, load, ground, back to - terminal
    wire(g, [[SRC_X, TOP], [lx, TOP], [lx, BOT], [SRC_X, BOT]]);
    const flow = svgEl("polyline", {
        points: `${SRC_X},${MID} ${SRC_X},${TOP} ${lx},${TOP} ${lx},${BOT} ${SRC_X},${BOT} ${SRC_X},${MID}`,
        class: "flow"
    });
    g.append(flow);
    drawArrows(g, lx);

    if (c.source === "pv") drawPV(g, SRC_X, c); else drawBattery(g, SRC_X, c);
    if (c.load === "block") drawBlock(g, lx, c); else drawLoadResistor(g, lx, c);
    drawShunt(g);
    drawGround(g);
    const sensorX = c.tOn === "source" ? SRC_X + 80 : lx - 100;
    drawSensor(g, sensorX, c.tOn === "source" ? SRC_X + 22 : lx - 44);

    // probe annotations, updated on every poll
    const vAt = c.acOut ? [lx + 162, MID + 56, "end"] : [SRC_X - 56, TOP - 12, "start"];
    g.append(svgEl("circle", { cx: c.acOut ? lx + 64 : SRC_X, cy: c.acOut ? MID : TOP, r: 3.5, class: "probe-dot" }));
    const probes = {
        v: label(g, vAt[0], vAt[1], "", "probe ch1", vAt[2]),
        i: label(g, SHUNT_X, TOP + 46, "", "probe ch2"),
        t: c.tOn === "source"
            ? label(g, sensorX - 50, MID + 58, "", "probe ch3", "start")
            : label(g, sensorX + 30, MID + 58, "", "probe ch3", "end"),
        p: label(g, lx, BOT + 40, "", "probe")
    };

    const box = document.getElementById("schematic");
    box.replaceChildren(svg);
    schematic = { id: d.id, type: d.type, c, svg, flow, probes };
}

// Dash speed grows with |I| on a log scale, so 50 mA and 4 A both visibly move
function flowSeconds(amps) {
    const unitsPerSecond = 20 + 60 * Math.log10(1 + 10 * Math.abs(amps));
    return 32 / unitsPerSecond;
}

function updateSchematic(d, last, limits) {
    if (!schematic || schematic.id !== d.id) buildSchematic(d);
    const { c, svg, flow, probes } = schematic;
    const v = last.voltage, i = last.currentA, t = last.tempC, p = v * i;
    const offline = d.status === "OFFLINE";
    const hasData = Number.isFinite(i);

    // "V(bat)=–V" reads like a negative voltage, so a node that never reported says so in words
    const probe = (n, digits, unit) => Number.isFinite(n) ? n.toFixed(digits) + unit : "no data";
    probes.v.textContent = `V(${c.vNet})=${probe(v, 2, "V")}` + (limits.vMark ? " " + limits.vMark : "");
    probes.i.textContent = `I(R_shunt)=${probe(i, Math.abs(i) < 1 ? 3 : 2, "A")}`;
    probes.t.textContent = `T(${c.tNet})=${probe(t, 1, "°C")}` + (limits.tOver ? " OVER" : "");
    probes.p.textContent = `P=V×I=${probe(p, Math.abs(p) < 10 ? 2 : 1, "W")}`;

    svg.classList.toggle("dead", offline || !hasData);
    svg.classList.toggle("v-over", !!limits.vMark);
    svg.classList.toggle("t-over", limits.tOver);
    svg.classList.toggle("reverse", i < 0);
    svg.classList.toggle("no-current", !hasData || i === 0);
    flow.style.setProperty("--flow-time", flowSeconds(i || 0).toFixed(2) + "s");

    let text = `Schematic of ${d.name}: ${c.sourceName} ${c.sourceRef}, current measured by an INA219 across a 0.1 ohm shunt, ` +
        `temperature by a DS18B20. Voltage ${fmt(v)} volts` + (limits.vMark ? `, ${limits.vMark.toLowerCase()} the safe range` : "") +
        `. Current ${fmt(i, 3)} amps. Temperature ${fmt(t, 1)} °C` + (limits.tOver ? `, over the ${d.maxTempC} °C limit` : "") +
        `. Power ${fmt(p)} watts.`;
    if (offline) text += " Device is offline, these are its last values.";
    svg.setAttribute("aria-label", text);
}

/* ---------- Bench-meter readouts ---------- */
// A <meter> gives a native, accessible bar graph; the browser picks the low/high/optimum colour
function readout(mode, channel, value, digits, unit, opts) {
    const box = el("div", "dmm " + channel + (opts.mark ? " over" : "") + (opts.hold ? " hold" : ""));
    const top = el("div", "dmm-top");
    const flags = el("span", "dmm-flags");
    // annunciators, like a bench DMM: words, not only colour
    if (opts.hold) flags.append(el("span", "ann", "HOLD"));
    if (opts.mark) flags.append(el("span", "ann ann-over", opts.mark));
    top.append(el("span", "dmm-mode", mode), flags);

    const reading = el("p", "dmm-value");
    reading.append(el("span", "digits", fmt(value, digits)), el("span", "unit", unit));
    box.append(top, reading);
    if (opts.max !== undefined) {
        const m = el("meter");
        for (const k of ["min", "max", "low", "high", "optimum"]) if (opts[k] !== undefined) m[k] = opts[k];
        m.value = Number.isFinite(value) ? value : opts.min;
        m.setAttribute("aria-label", mode + " bar graph");
        box.append(m);
    }
    box.append(el("span", "dmm-note", opts.note || ""));
    return box;
}

const ruleName = rule => rule.replace("_", " ");   // SENSOR_FAULT -> SENSOR FAULT

function uptime(s) {
    const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60);
    return h ? `${h} h ${m} min` : m ? `${m} min ${s % 60} s` : `${s} s`;
}

// ESP32 RSSI in dBm: above -60 is strong, below -80 drops packets
const signal = rssi => rssi >= -60 ? "strong" : rssi >= -70 ? "good" : rssi >= -80 ? "weak" : "very weak";

const sensorState = ok => ok === null ? "not fitted" : ok ? "✓ answering" : "✗ not answering";

function renderBoard(h) {
    const dl = document.getElementById("detail-board");
    document.getElementById("board-age").textContent = h ? "· report " + timeAgo(h.reportedAt) : "";
    if (!h) {
        dl.replaceChildren(el("dt", null, "Report"), el("dd", null, "none yet (firmware sends one every 10 s)"));
        return;
    }
    const rows = [
        ["Chip", `${h.chipModel} rev ${h.chipRevision}`],
        ["MAC", h.mac],
        ["Wi-Fi", `${h.rssi} dBm (${signal(h.rssi)})`],
        ["Uptime", uptime(h.uptimeS)],
        ["Free memory", Math.round(h.freeHeap / 1024) + " kB"],
        ["Last reset", h.resetReason, h.resetReason === "BROWNOUT" || h.resetReason === "PANIC"],
        ["INA219 (I2C)", sensorState(h.ina219Ok), h.ina219Ok === false],
        ["DS18B20 (OneWire)", sensorState(h.ds18b20Ok), h.ds18b20Ok === false],
        ["Failed sends", h.sendFailures, h.sendFailures > 0]
    ];
    // "bad" rows get a word and a class, not only a colour
    dl.replaceChildren(...rows.flatMap(([k, v, bad]) => [el("dt", null, k), el("dd", bad ? "bad" : null, String(v))]));
}

function stats(values) {
    if (!values.length) return [NaN, NaN, NaN];
    return [Math.min(...values), values.reduce((a, b) => a + b, 0) / values.length, Math.max(...values)];
}

async function loadDetail() {
    const d = devices.find(x => x.id === selectedId);
    if (!d) return;
    const c = CIRCUITS[d.type] || CIRCUITS.BATTERY;
    document.getElementById("detail-name").textContent = d.name;
    document.getElementById("detail-ref").textContent = designator(d) + " · " + typeName(d.type);
    document.getElementById("detail-empty").hidden = true;
    document.getElementById("detail").hidden = false;
    document.getElementById("detail-about").textContent = ABOUT[d.type] || "";
    document.getElementById("detail-status").replaceChildren(pill(d.status), seenLine(d));

    const stale = document.getElementById("detail-stale");
    stale.hidden = d.status !== "OFFLINE";
    stale.textContent = !d.lastSeenAt
        ? "This device has never sent a reading. Check its power and Wi-Fi connection."
        : "This device has not reported for " + age(d.lastSeenAt) + ". The values below are its last readings, not live data.";

    const readings = (await getJson(`${API}/devices/${d.id}/readings?limit=100`)).reverse();
    const last = readings[readings.length - 1] || {};
    const power = readings.map(r => r.voltage * r.currentA);
    const hold = d.status === "OFFLINE";

    const vSpan = d.maxVoltage - d.minVoltage;
    const vMark = last.voltage > d.maxVoltage ? "OVER" : last.voltage < d.minVoltage ? "UNDER" : "";
    const tOver = last.tempC > d.maxTempC;
    updateSchematic(d, last, { vMark, tOver });

    document.getElementById("detail-gauges").replaceChildren(
        readout(c.vMode, "ch1", last.voltage, 2, "V", {
            min: d.minVoltage - vSpan / 2, max: d.maxVoltage + vSpan / 2,
            low: d.minVoltage, high: d.maxVoltage, optimum: (d.minVoltage + d.maxVoltage) / 2,
            mark: vMark, hold, note: `limit ${d.minVoltage}–${d.maxVoltage} V`
        }),
        readout("DC A", "ch2", last.currentA, 3, "A", { hold, note: "no limit set" }),
        readout("TEMP", "ch3", last.tempC, 1, "°C", {
            min: -40, max: d.maxTempC * 1.5, high: d.maxTempC, optimum: 20, mark: tOver ? "OVER" : "", hold,
            note: tOver
                ? `limit ${d.maxTempC} °C · over by ${fmt(last.tempC - d.maxTempC, 1)}`
                : `limit ${d.maxTempC} °C · ${fmt(d.maxTempC - last.tempC, 1)} headroom`
        }),
        readout("POWER", "pw", last.voltage * last.currentA, 2, "W", { hold, note: "V × I" })
    );

    const vStats = stats(readings.map(r => r.voltage));
    const rows = [
        ["CH1", "Voltage (V)", vStats, `${d.minVoltage} – ${d.maxVoltage}`],
        ["CH2", "Current (A)", stats(readings.map(r => r.currentA)), "–"],
        ["CH3", "Temperature (°C)", stats(readings.map(r => r.tempC)), `≤ ${d.maxTempC}`],
        ["", "Power (W)", stats(power), "–"],
        // how far the supply sagged in this window: a long or thin USB cable shows up here
        ["", "Supply drop (V)", [NaN, NaN, vStats[2] - vStats[0]], "Vmax − Vmin"]
    ];
    document.getElementById("detail-stats").replaceChildren(...rows.map(([ch, name, [mn, avg, mx], range]) => {
        const th = el("th");
        th.scope = "row";
        if (ch) th.append(el("span", "ch-tag " + ch.toLowerCase(), ch));
        th.append(el("span", null, name));
        const tr = el("tr");
        tr.append(th, el("td", null, fmt(mn)), el("td", null, fmt(avg)), el("td", null, fmt(mx)), el("td", null, range));
        return tr;
    }));

    const info = [
        ["ID", d.id], ["Ref", designator(d)], ["Type", typeName(d.type)], ["Status", STATUS[d.status]?.label || d.status],
        ["Last seen", d.lastSeenAt ? new Date(d.lastSeenAt).toLocaleString() + " (" + timeAgo(d.lastSeenAt) + ")" : "never"],
        ["Readings", readings.length],
        ["Window", readings.length ? new Date(readings[0].recordedAt).toLocaleTimeString() + " – " + new Date(last.recordedAt).toLocaleTimeString() : "–"]
    ];
    document.getElementById("detail-info").replaceChildren(...info.flatMap(([k, v]) => [el("dt", null, k), el("dd", null, String(v))]));

    renderBoard(d.health);

    const mine = alerts.filter(a => a.deviceId === d.id).slice(0, 10);
    const list = document.getElementById("detail-alerts");
    list.replaceChildren(...mine.map(a => {
        const li = el("li");
        li.append(pill(a.status), el("span", "when", new Date(a.createdAt).toLocaleString()), el("span", "rule", ruleName(a.rule)), el("span", null, a.message));
        return li;
    }));
    if (!mine.length) list.append(el("li", "hint", "No alerts for this device."));

    drawChart(d, readings);
}

/* ---------- Oscilloscope chart ---------- */
// Chart.js draws on a canvas and can't read CSS, so let the browser resolve the token on a hidden element
const colorProbe = document.body.appendChild(el("span"));
colorProbe.hidden = true;
function cssColor(token) {
    colorProbe.style.color = `var(${token})`;
    return getComputedStyle(colorProbe).color;
}

// Next step in the 1-2-5 sequence, like the V/div knob on a scope
function niceStep(x) {
    const p = 10 ** Math.floor(Math.log10(x));
    for (const m of [1, 2, 5]) if (m * p >= x) return m * p;
    return 10 * p;
}

// Each channel gets about 2.5 of the 8 vertical divisions, at its own offset,
// so the three traces sit apart the way you would set them up on a bench scope
function channelScale(values, offsetDiv) {
    const finite = values.filter(Number.isFinite);
    if (!finite.length) return { perDiv: 1, min: -4 - offsetDiv, max: 4 - offsetDiv };
    const lo = Math.min(...finite), hi = Math.max(...finite);
    const perDiv = niceStep(Math.max(hi - lo, 0.001) / 2.5);
    const mid = (lo + hi) / 2;
    return { perDiv, min: mid - (4 + offsetDiv) * perDiv, max: mid + (4 - offsetDiv) * perDiv };
}

const perDivText = n => Number(n.toPrecision(3)).toString();

// 10 x 8 graticule with minor ticks on the centre lines, drawn under the traces
const graticule = {
    id: "graticule",
    beforeDatasetsDraw(c) {
        const { ctx, chartArea: a } = c;
        const dx = (a.right - a.left) / 10, dy = (a.bottom - a.top) / 8;
        ctx.save();
        ctx.strokeStyle = cssColor("--scope-grid");
        ctx.lineWidth = 1;
        ctx.setLineDash([1, 3]);
        ctx.beginPath();
        for (let i = 1; i < 10; i++) { ctx.moveTo(a.left + i * dx, a.top); ctx.lineTo(a.left + i * dx, a.bottom); }
        for (let j = 1; j < 8; j++) { ctx.moveTo(a.left, a.top + j * dy); ctx.lineTo(a.right, a.top + j * dy); }
        ctx.stroke();
        ctx.setLineDash([]);
        const cx = a.left + 5 * dx, cy = a.top + 4 * dy;
        ctx.beginPath();
        for (let i = 0; i <= 50; i++) { const x = a.left + i * dx / 5; ctx.moveTo(x, cy - 3); ctx.lineTo(x, cy + 3); }
        for (let j = 0; j <= 40; j++) { const y = a.top + j * dy / 5; ctx.moveTo(cx - 3, y); ctx.lineTo(cx + 3, y); }
        ctx.strokeRect(a.left + 0.5, a.top + 0.5, a.right - a.left - 1, a.bottom - a.top - 1);
        ctx.stroke();
        ctx.restore();
    },
    // channel number at the end of each trace and a name on each limit cursor, so colour is not the only key
    afterDatasetsDraw(c) {
        const { ctx, chartArea: a } = c;
        ctx.save();
        ctx.font = "500 11px 'IBM Plex Mono', monospace";
        c.data.datasets.forEach((ds, i) => {
            const pts = c.getDatasetMeta(i).data;
            if (!pts.length || (!ds.channel && !ds.cursor)) return;
            ctx.fillStyle = ds.borderColor;
            if (ds.cursor) {
                ctx.textAlign = "left";
                ctx.fillText(ds.cursor, a.left + 6, pts[0].y - 4);
            } else {
                const p = pts[pts.length - 1];
                ctx.textAlign = "right";
                ctx.fillText(ds.channel, a.right - 4, p.y - 6);
            }
        });
        ctx.restore();
    }
};

function drawChart(d, readings) {
    const labels = readings.map(r => new Date(r.recordedAt).toLocaleTimeString());
    const flat = v => readings.map(() => v);
    const volts = readings.map(r => r.voltage), amps = readings.map(r => r.currentA), temps = readings.map(r => r.tempC);
    const sv = channelScale([...volts, d.minVoltage, d.maxVoltage], 2.5);
    const si = channelScale(amps, 0);
    const st = channelScale([...temps, d.maxTempC], -2.5);

    const c1 = cssColor("--scope-ch1"), c2 = cssColor("--scope-ch2"), c3 = cssColor("--scope-ch3");
    const trace = { pointRadius: 0, borderWidth: 1.5, tension: 0 };
    const cursor = { borderDash: [6, 4], borderWidth: 1, pointRadius: 0 };
    const datasets = [
        { label: "CH1 Voltage (V)", channel: "1", data: volts, borderColor: c1, backgroundColor: c1, yAxisID: "y1", ...trace },
        { label: "CH2 Current (A)", channel: "2", data: amps, borderColor: c2, backgroundColor: c2, yAxisID: "y2", ...trace },
        { label: "CH3 Temp (°C)", channel: "3", data: temps, borderColor: c3, backgroundColor: c3, yAxisID: "y3", ...trace },
        { label: "V max", cursor: `V MAX ${d.maxVoltage}`, data: flat(d.maxVoltage), borderColor: c1, yAxisID: "y1", ...cursor },
        { label: "V min", cursor: `V MIN ${d.minVoltage}`, data: flat(d.minVoltage), borderColor: c1, yAxisID: "y1", ...cursor },
        { label: "T max", cursor: `T MAX ${d.maxTempC}`, data: flat(d.maxTempC), borderColor: c3, yAxisID: "y3", ...cursor }
    ];
    const axis = s => ({ display: false, min: s.min, max: s.max });

    // status line under the screen, like the channel readout row of a bench scope
    const seconds = readings.length > 1 ? (new Date(readings[readings.length - 1].recordedAt) - new Date(readings[0].recordedAt)) / 1000 : 0;
    const badge = (cls, ch, text) => {
        const b = el("span", "scope-badge " + cls);
        b.append(el("span", "ch-tag " + cls, ch), el("span", null, text));
        return b;
    };
    document.getElementById("scope-badges").replaceChildren(
        badge("ch1", "CH1", perDivText(sv.perDiv) + " V/div"),
        badge("ch2", "CH2", perDivText(si.perDiv) + " A/div"),
        badge("ch3", "CH3", perDivText(st.perDiv) + " °C/div"),
        el("span", "scope-badge time", "H " + (seconds ? perDivText(seconds / 10) : "–") + " s/div · " + readings.length + " pts")
    );

    if (chart) {
        chart.data.labels = labels;
        chart.data.datasets = datasets;
        Object.assign(chart.options.scales, { y1: axis(sv), y2: axis(si), y3: axis(st) });
        chart.update();
        return;
    }
    chart = new Chart(document.getElementById("chart"), {
        type: "line",
        data: { labels, datasets },
        plugins: [graticule],
        options: {
            animation: false,
            maintainAspectRatio: false,
            interaction: { mode: "index", intersect: false },
            layout: { padding: 0 },
            scales: { x: { display: false, offset: false }, y1: axis(sv), y2: axis(si), y3: axis(st) },
            plugins: {
                legend: { display: false },
                tooltip: {
                    filter: item => !!item.dataset.channel,
                    backgroundColor: cssColor("--scope-panel"),
                    titleFont: { family: "IBM Plex Mono" },
                    bodyFont: { family: "IBM Plex Mono" },
                    boxWidth: 8, boxHeight: 8
                }
            }
        }
    });
}

/* ---------- Alerts ---------- */
function renderAlerts() {
    const filter = document.getElementById("alert-filter").value;
    const shown = filter ? alerts.filter(a => a.status === filter) : alerts;
    const names = Object.fromEntries(devices.map(d => [d.id, d.name]));

    const body = document.getElementById("alerts");
    body.replaceChildren();
    for (const a of shown) {
        const row = el("tr");
        const ruleCell = el("td");
        ruleCell.append(el("span", "rule", ruleName(a.rule)));
        row.append(
            el("td", "time", new Date(a.createdAt).toLocaleString()),
            el("td", "device", names[a.deviceId] || "#" + a.deviceId),
            ruleCell,
            el("td", null, a.message)
        );
        const statusCell = el("td");
        statusCell.append(pill(a.status));
        row.append(statusCell);

        const actionCell = el("td");
        if (a.status === "OPEN") {
            const btn = el("button", "btn ack", "Acknowledge");
            btn.type = "button";
            btn.dataset.key = "ack-" + a.id;
            btn.setAttribute("aria-label", "Acknowledge alert: " + a.message);
            btn.addEventListener("click", () => acknowledge(a.id, btn));
            actionCell.append(btn);
        }
        row.append(actionCell);
        body.append(row);
    }
    const empty = document.getElementById("no-alerts");
    empty.textContent = filter === "OPEN" ? "No open alerts. Everything is within limits." : "No alerts.";
    empty.hidden = shown.length > 0;
    body.closest(".table-wrap").hidden = !shown.length; // a header with no rows looks broken
}

async function acknowledge(id, btn) {
    const hadFocus = document.activeElement === btn;
    btn.disabled = true;
    try {
        const res = await fetch(`${API}/alerts/${id}/acknowledge`, { method: "PATCH" });
        if (!res.ok && res.status !== 409) {
            alert("Could not acknowledge alert (HTTP " + res.status + ")");
        }
    } catch (err) {
        alert("Could not acknowledge alert (" + err.message + ")");
    }
    await refresh();
    // the button is gone now, so keyboard users continue at the next open alert (or the filter)
    if (hadFocus) (document.querySelector("button.ack") || document.getElementById("alert-filter")).focus();
}

function setLive(ok) {
    document.getElementById("live").className = "live " + (ok ? "on" : "down");
    document.getElementById("live-text").textContent = ok ? "Live" : "Disconnected";
}

async function refresh() {
    const error = document.getElementById("error");
    try {
        // shortcut: loads every alert each poll and filters in the browser; add paging once alerts reach the thousands
        [devices, alerts] = await Promise.all([getJson(`${API}/devices`), getJson(`${API}/alerts`)]);
        // open on the first device so the schematic is visible straight away
        if (selectedId === null && devices.length) selectedId = devices[0].id;
        renderSummary();
        keepFocus(renderDevices);
        keepFocus(renderAlerts);
        await loadDetail();
        document.getElementById("updated").textContent = new Date().toLocaleTimeString();
        setLive(true);
        error.hidden = true;
    } catch (err) {
        // keep the old data on screen but say clearly that it is stale
        const msg = "API not reachable (" + err.message + "). Data below is from the last update and may be out of date.";
        if (error.textContent !== msg) error.textContent = msg; // same text again would be re-announced every poll
        error.hidden = false;
        setLive(false);
    }
}

// Title block date: sv-SE happens to give an ISO-like "2026-12-13 16:05:09"
function tickClock() {
    document.getElementById("sheet-date").textContent = new Date().toLocaleString("sv-SE");
}

// Theme: follows the OS until the user picks one with the button, then the choice is remembered
const themeButton = document.getElementById("theme-toggle");
const lightQuery = matchMedia("(prefers-color-scheme: light)");

function currentTheme() {
    return document.documentElement.dataset.theme || (lightQuery.matches ? "light" : "dark");
}

function showThemeButton() {
    const next = currentTheme() === "dark" ? "light" : "dark";
    themeButton.replaceChildren(icon(next === "light" ? "sun" : "moon"), el("span", null, next === "light" ? "Light" : "Dark"));
    themeButton.setAttribute("aria-label", "Switch to " + next + " theme");
}

// The scope screen is dark in both themes, so the chart does not need redrawing on a theme change
themeButton.addEventListener("click", () => {
    const next = currentTheme() === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    localStorage.setItem("voltwatch-theme", next);
    showThemeButton();
});
lightQuery.addEventListener("change", showThemeButton);

showThemeButton();
tickClock();
setInterval(tickClock, 1000);
document.getElementById("alert-filter").addEventListener("change", renderAlerts);
refresh();
setInterval(refresh, POLL_MS);
