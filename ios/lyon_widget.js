// Widget iPhone (Scriptable) : passages T3/T6 à Gare de Villeurbanne et trains TER Part-Dieu / Bourgoin-Jallieu.
// Lit les JSON publiés par GitHub Pages (aucun identifiant ici).
// Installation : copier ce fichier dans Scriptable, puis ajouter le widget Scriptable à l'écran d'accueil.

const BASE = "https://manfer1984.github.io/timetable-train-widget/";
const STALE_MIN = 30; // au-delà, on affiche un avertissement

async function loadJSON(url) {
  const req = new Request(url + "?t=" + Date.now());
  req.timeoutInterval = 15;
  return await req.loadJSON();
}

function nowMin() {
  const d = new Date();
  return d.getHours() * 60 + d.getMinutes();
}

function toMin(hhmm) {
  const [h, m] = hhmm.split(":").map(Number);
  return h * 60 + m;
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

// Passages T3/T6 : liste déjà triée par le serveur ; on garde les heures à venir.
function upcomingPassages(list) {
  const now = nowMin();
  return (list || []).filter(p => p.time && toMin(p.time) >= now - 1);
}

function trainLine(t) {
  const flag = t.cancelled ? " (supprimé)" : (t.delay_min ? ` +${t.delay_min}` : "");
  return `${t.departure} → ${t.arrival}${flag}`;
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
  const tram = upcomingPassages(passages.data);
  const lines = ["T3", "T6"];
  for (const line of lines) {
    const next = tram.filter(p => p.line === line).slice(0, 3);
    if (next.length === 0) {
      addLine(w, `${line}  aucun passage`, 13, false, Color.gray());
      continue;
    }
    const txt = next
      .map(p => `${p.time}${p.direction === "outbound" ? "↑" : "↓"}${p.source === "scheduled" ? "*" : ""}`)
      .join("  ");
    addLine(w, `${line}  ${txt}`, 13, false);
  }

  w.addSpacer(6);

  // TER
  const data = trains.data || {};
  const toBJ = (data.to_bourgoin || []).slice(0, 3);
  const toPD = data.to_part_dieu || [];
  addLine(w, "Vers Bourgoin (matin)", 11, true, Color.orange());
  if (toBJ.length === 0) addLine(w, "aucun train", 12, false, Color.gray());
  for (const t of toBJ) addLine(w, trainLine(t), 12, false);

  w.addSpacer(4);
  addLine(w, "Vers Part-Dieu (arrivée 17h-18h)", 11, true, Color.orange());
  const pd = toPD.filter(t => toMin(t.arrival) >= 17 * 60 && toMin(t.arrival) < 18 * 60);
  if (pd.length === 0) addLine(w, "aucun train", 12, false, Color.gray());
  for (const t of pd.slice(0, 4)) addLine(w, trainLine(t), 12, false);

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
  await widget.presentMedium();
}
Script.complete();
