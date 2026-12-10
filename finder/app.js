"use strict";
const get = (id) => document.getElementById(id);
const names = {kugou: "酷狗音乐", bili: "哔哩哔哩", kuwo: "酷我音乐"};
const audio = get("audio");
const rows = new Map();
let searchController = null;
let selection = null;
let variation = 0;

async function api(path, options) {
  const response = await fetch(path, options);
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || "请求失败。");
  return data;
}

function queryPath(path, params) {
  return path + "?" + new URLSearchParams(params);
}

let sourcesLoaded = false;
let sourcesLoading = false;

function updateSourceFilter() {
  const text = get("source-filter").value.trim().toLowerCase();
  const options = [...get("extra-sources").children];
  for (const option of options) option.hidden = !option.dataset.search.includes(text);
  const selected = options.filter(option => option.firstElementChild.checked).length;
  const message = text && options.every(option => option.hidden) ? "没有找到这个来源。" : "";
  get("source-list-status").textContent = [message, selected ? "已额外选择 " + selected + " 个来源" : ""].filter(Boolean).join(" ");
}

get("source-picker").addEventListener("toggle", async (event) => {
  if (!event.currentTarget.open || sourcesLoaded || sourcesLoading) return;
  sourcesLoading = true;
  get("source-list-status").textContent = "正在读取 musicdl 来源…";
  try {
    const data = await api("api/sources");
    for (const source of data.sources) {
      if (Object.hasOwn(names, source.id)) continue;
      names[source.id] = source.label;
      const label = document.createElement("label");
      const input = document.createElement("input");
      input.type = "checkbox";
      input.name = "source";
      input.value = source.id;
      label.dataset.search = (source.label + " " + source.id).toLowerCase();
      label.append(input, document.createTextNode(source.label));
      get("extra-sources").append(label);
    }
    get("source-summary").textContent = "更多来源 · 共 " + data.sources.length + " 个";
    sourcesLoaded = true;
    updateSourceFilter();
  } catch (error) {
    get("source-list-status").textContent = error.message + " 可以收起后再打开重试。";
  } finally {
    sourcesLoading = false;
  }
});
get("source-filter").addEventListener("input", updateSourceFilter);
get("extra-sources").addEventListener("change", updateSourceFilter);

function timeLabel(value) {
  if (!value) return "—";
  const duration = Math.round(value);
  return Math.floor(duration / 60) + ":" + String(duration % 60).padStart(2, "0");
}

function setSelectionMarker() {
  for (const tr of get("tracks").children) {
    const active = tr.dataset.id === selection?.id;
    tr.classList.toggle("is-selected", active);
    tr.querySelector("button").setAttribute("aria-pressed", String(active));
  }
}

function addRow(row) {
  rows.set(row.id, row);
  const tr = document.createElement("tr");
  tr.dataset.id = row.id;
  const name = document.createElement("td");
  const title = document.createElement("div");
  title.className = "track-title";
  title.textContent = row.title;
  name.append(title);
  if (row.artist || row.album) {
    const extra = document.createElement("div");
    extra.className = "track-info";
    extra.textContent = [row.source === "bili" && row.artist ? "UP 主 " + row.artist : row.artist, row.album].filter(Boolean).join(" · ");
    name.append(extra);
  }
  const source = document.createElement("td");
  source.textContent = row.sourceLabel;
  const duration = document.createElement("td");
  duration.className = "duration";
  duration.textContent = timeLabel(row.seconds);
  const play = document.createElement("td");
  play.className = "action";
  const button = document.createElement("button");
  button.className = "listen";
  button.type = "button";
  button.textContent = "试听";
  button.setAttribute("aria-label", "试听 " + row.title);
  button.setAttribute("aria-pressed", "false");
  button.addEventListener("click", () => preview(row));
  play.append(button);
  tr.append(name, source, duration, play);
  get("tracks").append(tr);
}

get("search-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const query = get("query").value.trim();
  const sources = [...document.querySelectorAll('input[name="source"]:checked')].map((input) => input.value);
  if (!query || !sources.length) {
    get("search-status").textContent = query ? "请至少选择一个搜索来源。" : "请输入歌名。";
    return;
  }
  searchController?.abort();
  const controller = new AbortController();
  searchController = controller;
  rows.clear();
  get("tracks").replaceChildren();
  get("source-errors").replaceChildren();
  get("source-errors").hidden = true;
  get("table-wrap").hidden = true;
  get("count").textContent = "";
  get("search-status").hidden = false;
  let pending = sources.length;
  let failures = 0;
  get("search-status").textContent = "正在搜索，可以先试听已返回的结果。";
  async function searchOne(source) {
    try {
      const data = await api(queryPath("api/search", {source, q: query}), {signal: controller.signal});
      if (controller.signal.aborted) return;
      for (const row of data.rows) if (!rows.has(row.id)) addRow(row);
      get("table-wrap").hidden = !rows.size;
      setSelectionMarker();
    } catch (error) {
      if (controller.signal.aborted) return;
      failures += 1;
      const item = document.createElement("li");
      item.textContent = names[source] + " · " + error.message;
      get("source-errors").append(item);
      get("source-errors").hidden = false;
    } finally {
      if (!controller.signal.aborted) {
        pending -= 1;
        get("count").textContent = rows.size ? rows.size + " 条" : "";
        if (!pending) {
          get("search-status").hidden = !!rows.size;
          if (!rows.size) get("search-status").textContent = failures === sources.length ? "本次没有取到搜索结果。" : "没找到匹配的歌曲。可以改一下歌名或版本关键词。";
        }
      }
    }
  }
  const remaining = sources.values();
  await Promise.all(Array.from({length: Math.min(4, sources.length)}, async () => {
    for (const source of remaining) {
      if (controller.signal.aborted) return;
      await searchOne(source);
    }
  }));
});

async function preview(row) {
  const ticket = ++variation;
  selection = row;
  if (matchMedia("(max-width:760px)").matches) get("player").scrollIntoView({block:"start",behavior:"smooth"});
  setSelectionMarker();
  audio.pause();
  audio.removeAttribute("src");
  audio.load();
  audio.hidden = true;
  get("selected-title").textContent = row.title;
  get("selected-meta").textContent = [row.sourceLabel, row.source === "bili" && row.artist ? "UP 主 " + row.artist : row.artist, timeLabel(row.seconds)].filter(Boolean).join(" · ");
  get("selected-meta").hidden = false;
  get("player-actions").hidden = false;
  get("save").disabled = true;
  get("save").textContent = "下载 MP3";
  const original = get("original");
  original.hidden = !row.url.startsWith("https://");
  if (!original.hidden) original.href = row.url;
  else original.removeAttribute("href");
  get("player-status").textContent = "正在准备试听，首次连接音乐源可能需要一点时间。";
  try {
    const data = await api(queryPath("api/prepare", {id: row.id}), {method: "POST"});
    if (variation !== ticket) return;
    audio.src = queryPath("api/audio", {id: row.id});
    audio.hidden = false;
    get("save").disabled = false;
    get("player-status").textContent = "试听时长 " + timeLabel(data.seconds) + "，可以拖动进度条。";
    try { await audio.play(); } catch (error) {
      if (variation === ticket && error.name === "NotAllowedError") get("player-status").textContent = "点播放器上的播放键开始试听。";
    }
  } catch (error) {
    if (variation === ticket) get("player-status").textContent = error.message;
  }
}

audio.addEventListener("error", () => {
  if (!audio.hidden && audio.getAttribute("src")) get("player-status").textContent = "播放器没能打开音频，请重新试听或换一个来源。";
});

get("save").addEventListener("click", async () => {
  if (!selection) return;
  const ticket = variation;
  const button = get("save");
  button.disabled = true;
  button.textContent = "保存中…";
  try {
    const result = await api(queryPath("api/save", {id: selection.id}), {method: "POST"});
    if (ticket === variation) get("player-status").textContent = "已保存 · " + result.filename;
  } catch (error) {
    if (ticket === variation) get("player-status").textContent = error.message;
  } finally {
    if (ticket === variation) {
      button.disabled = false;
      button.textContent = "下载 MP3";
    }
  }
});

get("folder").addEventListener("click", async () => {
  try { await api("api/folder", {method: "POST"}); } catch (error) {
    get("search-status").hidden = false;
    get("search-status").textContent = "无法打开下载文件夹 · " + error.message;
  }
});



