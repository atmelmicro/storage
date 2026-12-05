const STANDARD_CATEGORIES = [
  "Resistors",
  "Capacitors",
  "Inductors",
  "Diodes & Opto",
  "Transistors",
  "ICs & Power",
  "Microcontrollers",
  "Connectors",
  "Switches & Relays",
  "Crystals & Timing",
  "Sensors",
  "Protection",
  "Other",
  "Uncategorized",
];

const state = {
  q: "",
  category: "",
  source: "",
  inStock: "",
  sort: "updated_at",
  dir: "desc",
  categories: [],
  components: [],
  pendingLookupMeta: null,
};

const els = {
  categoryList: document.getElementById("category-list"),
  sourceList: document.getElementById("source-list"),
  stockList: document.getElementById("stock-list"),
  resetBtn: document.getElementById("reset-filters"),
  searchInput: document.getElementById("search-input"),
  sortSelect: document.getElementById("sort-select"),
  stats: document.getElementById("summary-stats"),
  tbody: document.getElementById("parts-tbody"),
  emptyState: document.getElementById("empty-state"),
  toggleAddBtn: document.getElementById("toggle-add-btn"),
  addModal: document.getElementById("add-modal"),
  closeAddModalBtn: document.getElementById("close-add-modal-btn"),
  cancelAddModalBtn: document.getElementById("cancel-add-modal-btn"),
  addForm: document.getElementById("add-form"),
  addSource: document.getElementById("add-source"),
  addCode: document.getElementById("add-code"),
  addLookupBtn: document.getElementById("add-lookup-btn"),
  addQty: document.getElementById("add-qty"),
  addLocation: document.getElementById("add-location"),
  addMfrPn: document.getElementById("add-mfr-pn"),
  addMfr: document.getElementById("add-mfr"),
  addCategory: document.getElementById("add-category"),
  addValue: document.getElementById("add-value"),
  addPackage: document.getElementById("add-package"),
  addDesc: document.getElementById("add-desc"),
  addStatus: document.getElementById("add-status"),
  categoryDatalist: document.getElementById("category-datalist"),
};

let searchTimer = null;

function init() {
  bindEvents();
  refresh();
}

function bindEvents() {
  els.searchInput.addEventListener("input", () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(() => {
      state.q = els.searchInput.value.trim();
      refresh();
    }, 120);
  });

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && isAddModalOpen()) {
      e.preventDefault();
      closeAddModal();
      return;
    }
    if (e.key === "/" && !isAddModalOpen() && !isTextInput(document.activeElement)) {
      e.preventDefault();
      els.searchInput.focus();
      els.searchInput.select();
    } else if (e.key === "Escape" && document.activeElement === els.searchInput) {
      els.searchInput.value = "";
      state.q = "";
      els.searchInput.blur();
      refresh();
    }
  });

  els.sortSelect.addEventListener("change", () => {
    const [sort, dir] = els.sortSelect.value.split(":");
    state.sort = sort;
    state.dir = dir;
    refresh();
  });

  els.sourceList.addEventListener("click", (e) => {
    const btn = e.target.closest("button[data-source]");
    if (!btn) return;
    state.source = btn.dataset.source;
    updateButtonGroup(els.sourceList, "source", state.source);
    refresh();
  });

  els.stockList.addEventListener("click", (e) => {
    const btn = e.target.closest("button[data-stock]");
    if (!btn) return;
    state.inStock = btn.dataset.stock;
    updateButtonGroup(els.stockList, "stock", state.inStock);
    refresh();
  });

  els.resetBtn.addEventListener("click", () => {
    state.q = "";
    state.category = "";
    state.source = "";
    state.inStock = "";
    els.searchInput.value = "";
    updateButtonGroup(els.sourceList, "source", "");
    updateButtonGroup(els.stockList, "stock", "");
    refresh();
  });

  els.toggleAddBtn.addEventListener("click", openAddModal);
  els.closeAddModalBtn.addEventListener("click", closeAddModal);
  els.cancelAddModalBtn.addEventListener("click", closeAddModal);
  els.addModal.addEventListener("click", (e) => {
    if (e.target === els.addModal) {
      closeAddModal();
    }
  });

  els.addLookupBtn.addEventListener("click", handleLookup);
  els.addForm.addEventListener("submit", handleAddSubmit);
}

function isAddModalOpen() {
  return !els.addModal.hidden;
}

function openAddModal() {
  setAddStatus("");
  els.addModal.hidden = false;
  els.addCode.focus();
}

function closeAddModal() {
  els.addModal.hidden = true;
  els.toggleAddBtn.focus();
}

function isTextInput(el) {
  if (!el) return false;
  const tag = el.tagName;
  return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT";
}

function updateButtonGroup(container, key, value) {
  container.querySelectorAll("button").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset[key] === value);
  });
}

async function refresh() {
  const params = new URLSearchParams();
  if (state.q) params.set("q", state.q);
  if (state.category) params.set("category", state.category);
  if (state.source) params.set("source", state.source);
  if (state.inStock) params.set("inStock", state.inStock);
  params.set("sort", state.sort);
  params.set("dir", state.dir);

  const hasFilter = Boolean(state.q || state.category || state.source || state.inStock);
  els.resetBtn.hidden = !hasFilter;

  try {
    const res = await fetch(`/api/components?${params.toString()}`);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = await res.json();
    state.components = data.components || [];
    state.categories = data.categories || [];
    renderCategories();
    renderCategoryDatalist();
    renderTable();
    els.stats.textContent = `${data.totalItems} items · ${data.totalUnits} pcs`;
  } catch (err) {
    els.stats.textContent = `error: ${err.message}`;
  }
}

function renderCategories() {
  const totalAll = state.categories.reduce((acc, c) => acc + c.itemCount, 0);
  els.categoryList.innerHTML = "";

  els.categoryList.appendChild(makeCategoryItem("", "All", totalAll));
  for (const cat of state.categories) {
    els.categoryList.appendChild(makeCategoryItem(cat.name, cat.name, cat.itemCount));
  }
}

function makeCategoryItem(value, label, count) {
  const li = document.createElement("li");
  const btn = document.createElement("button");
  btn.type = "button";
  if (state.category === value) btn.classList.add("active");

  const nameSpan = document.createElement("span");
  nameSpan.textContent = label;
  const countSpan = document.createElement("span");
  countSpan.className = "count";
  countSpan.textContent = String(count);

  btn.append(nameSpan, countSpan);
  btn.addEventListener("click", () => {
    state.category = value;
    refresh();
  });
  li.appendChild(btn);
  return li;
}

function getAllCategoryNames() {
  const set = new Set(STANDARD_CATEGORIES);
  for (const c of state.categories) {
    if (c.name) set.add(c.name);
  }
  return Array.from(set).sort((a, b) => a.localeCompare(b));
}

function renderCategoryDatalist() {
  els.categoryDatalist.innerHTML = "";
  for (const name of getAllCategoryNames()) {
    const opt = document.createElement("option");
    opt.value = name;
    els.categoryDatalist.appendChild(opt);
  }
}

function renderTable() {
  els.tbody.innerHTML = "";
  els.emptyState.hidden = state.components.length > 0;

  const allCategories = getAllCategoryNames();

  for (const item of state.components) {
    const tr = document.createElement("tr");
    if (item.quantity === 0) tr.classList.add("out-of-stock");

    // Part #
    const tdPart = document.createElement("td");
    tdPart.className = "col-part mono";
    const partWrap = document.createElement("div");
    partWrap.className = "part-cell";
    const partLabel = item.manufacturerPartNumber || item.scannedCode;
    if (item.productUrl) {
      const a = document.createElement("a");
      a.className = "part-link part-label";
      a.href = item.productUrl;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = partLabel;
      a.title = partLabel;
      partWrap.appendChild(a);
    } else {
      const span = document.createElement("span");
      span.className = "part-label";
      span.textContent = partLabel;
      span.title = partLabel;
      partWrap.appendChild(span);
    }
    if (item.datasheetUrl) {
      const pdf = document.createElement("a");
      pdf.className = "pdf-link";
      pdf.href = item.datasheetUrl;
      pdf.target = "_blank";
      pdf.rel = "noopener noreferrer";
      pdf.textContent = "pdf";
      pdf.title = "Open datasheet";
      partWrap.appendChild(pdf);
    }
    tdPart.appendChild(partWrap);

    // Code + Source
    const tdCode = document.createElement("td");
    tdCode.className = "col-code mono";
    const codeWrap = document.createElement("div");
    codeWrap.className = "code-cell";
    const srcTag = document.createElement("span");
    srcTag.className = "source-tag";
    srcTag.textContent = item.source;
    const codeVal = item.distributorPartNumber || item.scannedCode;
    const codeSpan = document.createElement("span");
    codeSpan.className = "code-text";
    codeSpan.textContent = codeVal;
    codeSpan.title = codeVal;
    codeWrap.append(srcTag, codeSpan);
    tdCode.appendChild(codeWrap);

    // Manufacturer
    const tdMfr = document.createElement("td");
    tdMfr.className = "col-mfr";
    tdMfr.textContent = item.manufacturer || "—";
    if (item.manufacturer) tdMfr.title = item.manufacturer;

    // Category (inline select)
    const tdCat = document.createElement("td");
    tdCat.className = "col-cat";
    const catSelect = document.createElement("select");
    catSelect.className = "inline-select";
    const catOptions = allCategories.includes(item.category)
      ? allCategories
      : [item.category, ...allCategories];
    for (const name of catOptions) {
      const opt = document.createElement("option");
      opt.value = name;
      opt.textContent = name;
      if (name === item.category) opt.selected = true;
      catSelect.appendChild(opt);
    }
    catSelect.addEventListener("change", () => {
      patchComponent(item.id, { category: catSelect.value });
    });
    tdCat.appendChild(catSelect);

    // Value (inline edit; intentionally blank when not applicable)
    const tdVal = document.createElement("td");
    tdVal.className = "col-val";
    const valInput = document.createElement("input");
    valInput.type = "text";
    valInput.className = "inline-input val-edit";
    valInput.value = item.value || "";
    valInput.placeholder = "";
    valInput.ariaLabel = "Value";
    if (item.value) valInput.title = item.value;
    const saveVal = () => {
      const next = valInput.value.trim();
      if (next !== (item.value || "")) {
        patchComponent(item.id, { value: next });
      }
    };
    valInput.addEventListener("blur", saveVal);
    valInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        valInput.blur();
      }
    });
    tdVal.appendChild(valInput);

    // Package
    const tdPkg = document.createElement("td");
    tdPkg.className = "col-pkg";
    tdPkg.textContent = item.packageType || "—";
    if (item.packageType) tdPkg.title = item.packageType;

    // Description
    const tdDesc = document.createElement("td");
    tdDesc.className = "col-desc";
    const descDiv = document.createElement("div");
    descDiv.className = "desc-text";
    descDiv.textContent = item.description || item.subcategory || "—";
    descDiv.title = item.description || "";
    tdDesc.appendChild(descDiv);

    // Location (inline edit)
    const tdLoc = document.createElement("td");
    tdLoc.className = "col-loc";
    const locInput = document.createElement("input");
    locInput.type = "text";
    locInput.className = "inline-input loc-edit";
    locInput.value = item.location || "";
    locInput.placeholder = "—";
    const saveLoc = () => {
      const next = locInput.value.trim();
      if (next !== (item.location || "")) {
        patchComponent(item.id, { location: next });
      }
    };
    locInput.addEventListener("blur", saveLoc);
    locInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        locInput.blur();
      }
    });
    tdLoc.appendChild(locInput);

    // Quantity (inline stepper + direct input)
    const tdQty = document.createElement("td");
    tdQty.className = "col-qty";
    const qtyWrap = document.createElement("div");
    qtyWrap.className = "qty-cell";

    const minusBtn = document.createElement("button");
    minusBtn.type = "button";
    minusBtn.className = "qty-btn";
    minusBtn.textContent = "-";
    minusBtn.addEventListener("click", () => {
      patchComponent(item.id, { quantityDelta: -1 });
    });

    const qtyInput = document.createElement("input");
    qtyInput.type = "number";
    qtyInput.min = "0";
    qtyInput.className = "qty-num";
    qtyInput.value = String(item.quantity);
    const saveQty = () => {
      const parsed = parseInt(qtyInput.value, 10);
      if (Number.isNaN(parsed) || parsed < 0) {
        qtyInput.value = String(item.quantity);
        return;
      }
      if (parsed !== item.quantity) {
        patchComponent(item.id, { quantity: parsed });
      }
    };
    qtyInput.addEventListener("blur", saveQty);
    qtyInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        qtyInput.blur();
      }
    });

    const plusBtn = document.createElement("button");
    plusBtn.type = "button";
    plusBtn.className = "qty-btn";
    plusBtn.textContent = "+";
    plusBtn.addEventListener("click", () => {
      patchComponent(item.id, { quantityDelta: 1 });
    });

    qtyWrap.append(minusBtn, qtyInput, plusBtn);
    tdQty.appendChild(qtyWrap);

    // Delete (two-step inline confirm)
    const tdAct = document.createElement("td");
    tdAct.className = "col-act";
    const delBtn = document.createElement("button");
    delBtn.type = "button";
    delBtn.className = "del-btn";
    delBtn.textContent = "×";
    delBtn.title = "Delete";
    let confirmTimer = null;
    delBtn.addEventListener("click", () => {
      if (delBtn.classList.contains("confirm")) {
        clearTimeout(confirmTimer);
        deleteComponent(item.id);
      } else {
        delBtn.classList.add("confirm");
        delBtn.textContent = "del?";
        confirmTimer = setTimeout(() => {
          delBtn.classList.remove("confirm");
          delBtn.textContent = "×";
        }, 2500);
      }
    });
    tdAct.appendChild(delBtn);

    tr.append(tdPart, tdCode, tdMfr, tdCat, tdVal, tdPkg, tdDesc, tdLoc, tdQty, tdAct);
    els.tbody.appendChild(tr);
  }
}

async function patchComponent(id, payload) {
  try {
    const res = await fetch(`/api/components/${id}`, {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    await refresh();
  } catch (err) {
    els.stats.textContent = `update failed: ${err.message}`;
  }
}

async function deleteComponent(id) {
  try {
    const res = await fetch(`/api/components/${id}`, { method: "DELETE" });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    await refresh();
  } catch (err) {
    els.stats.textContent = `delete failed: ${err.message}`;
  }
}

function setAddStatus(message) {
  els.addStatus.textContent = message;
  els.addStatus.hidden = !message;
}

async function handleLookup() {
  const source = els.addSource.value;
  const code = els.addCode.value.trim();
  if (!code) {
    setAddStatus("enter a code first");
    return;
  }
  if (source === "MANUAL") {
    setAddStatus("lookup only applies to LCSC or Mouser");
    return;
  }

  setAddStatus("looking up...");
  try {
    const res = await fetch("/api/lookup", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ source, code }),
    });
    const data = await res.json();
    if (!res.ok) {
      setAddStatus(data.error || `lookup failed (${res.status})`);
      return;
    }
    const c = data.component;
    state.pendingLookupMeta = c;
    els.addMfrPn.value = c.manufacturerPartNumber || "";
    els.addMfr.value = c.manufacturer || "";
    els.addCategory.value = c.category || "";
    els.addValue.value = c.value || "";
    els.addPackage.value = c.packageType || "";
    els.addDesc.value = c.description || "";
    setAddStatus(`found: ${c.manufacturer || ""} ${c.manufacturerPartNumber || c.scannedCode}`.trim());
  } catch (err) {
    setAddStatus(`lookup error: ${err.message}`);
  }
}

async function handleAddSubmit(e) {
  e.preventDefault();
  const code = els.addCode.value.trim();
  const qty = parseInt(els.addQty.value, 10);
  if (!code || Number.isNaN(qty) || qty < 0) {
    setAddStatus("valid code and non-negative quantity required");
    return;
  }

  const meta = state.pendingLookupMeta && state.pendingLookupMeta.scannedCode.toUpperCase() === code.toUpperCase()
    ? state.pendingLookupMeta
    : null;

  const payload = {
    source: els.addSource.value,
    scannedCode: code,
    manufacturerPartNumber: els.addMfrPn.value.trim(),
    distributorPartNumber: meta ? meta.distributorPartNumber : "",
    manufacturer: els.addMfr.value.trim(),
    category: els.addCategory.value.trim(),
    subcategory: meta ? meta.subcategory : "",
    value: els.addValue.value.trim(),
    packageType: els.addPackage.value.trim(),
    description: els.addDesc.value.trim(),
    datasheetUrl: meta ? meta.datasheetUrl : "",
    productUrl: meta ? meta.productUrl : "",
    quantity: qty,
    location: els.addLocation.value.trim(),
    mode: "add",
  };

  setAddStatus("saving...");
  try {
    const res = await fetch("/api/components", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
    const data = await res.json();
    if (!res.ok) {
      setAddStatus(data.error || `save failed (${res.status})`);
      return;
    }
    els.addForm.reset();
    els.addQty.value = "1";
    state.pendingLookupMeta = null;
    setAddStatus("");
    await refresh();
    closeAddModal();
  } catch (err) {
    setAddStatus(`save error: ${err.message}`);
  }
}

init();
