// Widget iPhone (Scriptable) : passages T3/T6 à Gare de Villeurbanne, bus TB12 à Montchat Place Ronde et trains TER Part-Dieu / Bourgoin-Jallieu.
// Lit les JSON publiés par GitHub Pages (aucun identifiant ici).
// Installation : copier ce fichier dans Scriptable, puis ajouter un grand widget Scriptable à l'écran d'accueil.

const BASE = "https://manfer1984.github.io/timetable-train-widget/";
const STALE_MIN = 30; // au-delà, on affiche un avertissement

async function loadJSON(url) {
  const req = new Request(url + "?t=" + Date.now());
  req.timeoutInterval = 15;
  return await req.loadJSON();
}

const PARIS_FORMAT = new Intl.DateTimeFormat("en-US", {
  timeZone: "Europe/Paris", hourCycle: "h23",
  year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
});

// Date et heure de Paris d'un instant, quel que soit le fuseau du téléphone.
function parisParts(date) {
  const p = {};
  for (const part of PARIS_FORMAT.formatToParts(date)) p[part.type] = Number(part.value);
  p.hour %= 24;
  return p;
}

// Instant correspondant à une date et une heure de Paris.
function parisDate(year, month, day, hour, minute) {
  const wall = Date.UTC(year, month - 1, day, hour, minute);
  const offset = ms => {
    const p = parisParts(new Date(ms));
    return Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute) - ms;
  };
  const first = wall - offset(wall);
  return new Date(wall - offset(first));
}

const HOUR_MS = 3600000;

// "HH:MM" aujourd'hui (Paris) ; demain si c'est passé de plus de 12 heures.
function passageDate(hhmm) {
  const [h, m] = hhmm.split(":").map(Number);
  const today = parisParts(new Date());
  let d = parisDate(today.year, today.month, today.day, h, m);
  if (Date.now() - d > 12 * HOUR_MS) d = parisDate(today.year, today.month, today.day + 1, h, m);
  // Juste après minuit, un passage de 23:55 est celui d'hier.
  else if (d - Date.now() > 12 * HOUR_MS) d = parisDate(today.year, today.month, today.day - 1, h, m);
  return d;
}

// Heure d'un train : datée du jour du fichier si présent (avant 05:00 = le lendemain).
function trainDate(day, hhmm) {
  if (!day) return passageDate(hhmm);
  const [y, mo, d] = day.split("-").map(Number);
  const [h, m] = hhmm.split(":").map(Number);
  return parisDate(y, mo, h < 5 ? d + 1 : d, h, m);
}

function isUpcoming(date) {
  return date.getTime() >= Date.now() - 60000;
}

function ageMin(iso) {
  return Math.round((Date.now() - Date.parse(iso)) / 60000);
}

function addLine(stack, text, size, weight, color) {
  const t = stack.addText(text);
  t.font = Font.systemFont(size);
  if (weight) t.font = Font.boldSystemFont(size);
  t.textColor = color || Color.white();
  t.lineLimit = 1;
  return t;
}

// Passages : on garde les heures à venir, dans l'ordre chronologique.
function upcomingPassages(list) {
  return (Array.isArray(list) ? list : [])
    .filter(p => p.time)
    .map(p => ({ p, at: passageDate(p.time) }))
    .filter(x => isUpcoming(x.at))
    .sort((a, b) => a.at - b.at)
    .map(x => x.p);
}

// Passages groupés par destination ("destination_name", sinon la ligne), groupes dans
// l'ordre de leur prochain passage : 2 groupes au plus par ligne, 2 passages par groupe,
// 6 passages au total (chaque groupe en reçoit un avant qu'un groupe en ait deux).
function groupPassages(list) {
  const groups = new Map();
  for (const p of list) {
    const key = `${p.line}|${p.destination_name || ""}`;
    if (!groups.has(key)) {
      const title = p.destination_name ? `Vers ${p.destination_name}` : p.line;
      groups.set(key, { line: p.line, title, all: [], rows: [] });
    }
    groups.get(key).all.push(p);
  }
  const perLine = {};
  const shown = [...groups.values()].filter(g => {
    perLine[g.line] = (perLine[g.line] || 0) + 1;
    return perLine[g.line] <= 2;
  });
  let total = 0;
  for (let i = 0; i < 2; i++) {
    for (const g of shown) {
      if (total < 6 && g.all[i]) {
        g.rows.push(g.all[i]);
        total++;
      }
    }
  }
  return shown.filter(g => g.rows.length > 0);
}

// Un groupe : "Vers …" en gris, puis une ligne "T3  23:59" par passage.
function passageGroup(column, group) {
  addLine(column, group.title, 10, true, Color.gray());
  for (const p of group.rows) {
    const row = column.addStack();
    row.spacing = 6;
    addLine(row, p.line, 11, false);
    if (p.cancelled) addLine(row, "Annulé", 12, true, Color.red());
    else addLine(row, `${p.time}${p.source === "scheduled" ? "*" : ""}`, 12, true);
  }
}

// Les groupes sont placés deux par deux, côte à côte, pour tenir dans le widget.
function passageGroups(w, list) {
  const groups = groupPassages(list);
  if (groups.length === 0) {
    addLine(w, "aucun passage", 12, false, Color.gray());
    return;
  }
  for (let i = 0; i < groups.length; i += 2) {
    const line = w.addStack();
    line.topAlignContent();
    for (const group of groups.slice(i, i + 2)) {
      const column = line.addStack();
      column.layoutVertically();
      column.size = new Size(140, 0);
      passageGroup(column, group);
    }
  }
}

function trainLine(w, t) {
  if (t.cancelled) {
    addLine(w, "Annulé", 12, false, Color.red());
    return;
  }
  const delay = t.delay_min ? ` +${t.delay_min}` : "";
  addLine(w, `${t.departure} → ${t.arrival}${delay}`, 12, false);
}

async function buildWidget() {
  const w = new ListWidget();
  w.backgroundColor = new Color("#14171f");
  w.setPadding(10, 12, 10, 12);

  let passages, trains;
  try {
    passages = await loadJSON(BASE + "passages.json");
    trains = await loadJSON(BASE + "trains.json");
  } catch (e) {
    addLine(w, "Données indisponibles", 14, true, Color.red());
    addLine(w, "Vérifiez la connexion.", 11, false, Color.gray());
    return w;
  }

  const stale = ageMin(passages.generated_at) > STALE_MIN;

  // En-tête
  const head = w.addStack();
  head.addSpacer();
  const h = addLine(head, "Villeurbanne · Part-Dieu", 13, true, Color.cyan());
  head.addSpacer();
  w.addSpacer(4);

  // Tram T3 / T6 à Gare de Villeurbanne
  const upcoming = upcomingPassages(passages.data);
  addLine(w, "Tram · Gare de Villeurbanne", 11, true, Color.orange());
  passageGroups(w, upcoming.filter(p => p.line === "T3" || p.line === "T6"));

  w.addSpacer(4);

  // Bus TB12 ; les anciens fichiers n'ont pas toujours "stop_name".
  addLine(w, "Bus · Montchat Place Ronde", 11, true, Color.orange());
  passageGroups(w, upcoming.filter(p =>
    p.line === "TB12" && (!p.stop_name || p.stop_name === "Montchat Place Ronde")));

  w.addSpacer(6);

  // TER ("data" est une liste vide si la collecte a échoué)
  const data = trains.data || {};
  const toBJ = (data.to_bourgoin || []).slice(0, 3);
  addLine(w, "Train", 13, true, Color.cyan());
  addLine(w, "Vers Bourgoin", 11, true, Color.orange());
  if (toBJ.length === 0) addLine(w, "aucun train", 12, false, Color.gray());
  for (const t of toBJ) trainLine(w, t);

  w.addSpacer(4);
  addLine(w, "Vers Part-Dieu", 11, true, Color.orange());
  // Arrivées de 17:00 à 19:00 (Paris), heures passées masquées.
  const pd = (data.to_part_dieu || [])
    .filter(t => t.arrival >= "17:00" && t.arrival < "19:00")
    .filter(t => isUpcoming(trainDate(data.date, t.arrival)))
    .slice(0, 4);
  if (pd.length === 0) addLine(w, "aucun train", 12, false, Color.gray());
  for (const t of pd) trainLine(w, t);

  w.addSpacer();
  const footer = addLine(w,
    `${stale ? "⚠ données anciennes · " : ""}maj ${ageMin(passages.generated_at)} min`,
    9, false, stale ? Color.red() : Color.gray());
  return w;
}

const widget = await buildWidget();
if (config.runsInWidget) {
  Script.setWidget(widget);
} else {
  await widget.presentLarge();
}
Script.complete();
