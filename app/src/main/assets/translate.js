/*
 * GitPocket in-page translator.
 *
 * Runs inside the WebView. collect() returns a JSON string describing unique English text
 * segments and the DOM text nodes they belong to; native code translates them in batches and
 * calls apply(translations) to swap node values in place (never innerHTML, so page structure,
 * links, scripts and code blocks stay intact). restore() puts every original value back.
 */
(function () {
  if (window.__gpTranslator) {
    return;
  }

  var MAX_SEGMENTS = 600;
  var MAX_TOTAL_CHARS = 60000;
  var MAX_SEGMENT_CHARS = 8000;

  var SKIP_SELECTOR = [
    'script', 'style', 'noscript', 'template', 'code', 'pre', 'kbd', 'samp', 'var',
    'textarea', 'input', 'select', 'option', 'svg', 'math', 'canvas', 'iframe',
    'object', 'embed', 'audio', 'video',
    '[translate="no"]',
    '[contenteditable]:not([contenteditable="false"])',
    '[hidden]',
    '[aria-hidden="true"]',
    '.sr-only', '.visually-hidden',
    '.blob-code', '.blob-code-inner', '.highlight',
    '.CodeMirror', '.cm-editor', '.react-code-lines', '.react-code-text',
    'a[href*="/blob/"]', 'a[href*="/tree/"]', 'a[href*="/raw/"]'
  ].join(',');

  var state = {
    entries: [],
    translated: false,
    truncated: false
  };

  function trim(value) {
    return value ? String(value).replace(/^\s+|\s+$/g, '') : '';
  }

  function shouldTranslate(raw) {
    var t = trim(raw);
    if (t.length < 2 || t.length > MAX_SEGMENT_CHARS) {
      return false;
    }
    // Already contains Chinese / Japanese / Korean characters: keep as-is.
    if (/[\u3400-\u9fff\u3040-\u30ff\uac00-\ud7af]/.test(t)) {
      return false;
    }
    if (!/[A-Za-z]/.test(t)) {
      return false;
    }
    if (/^(https?:\/\/|www\.)\S+$/i.test(t)) {
      return false;
    }
    if (/^[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}$/.test(t)) {
      return false;
    }
    if (!/\s/.test(t)) {
      // A single token: only translate title-case words such as "Settings" or "Repositories".
      // Lowercase identifiers (main, docs), file names, versions and ALL-CAPS acronyms are kept.
      if (/\d/.test(t)) {
        return false;
      }
      if (/[._\/\\@#:=\{\}\[\]<>+~|`$^]/.test(t)) {
        return false;
      }
      if (!/^[A-Z][A-Za-z'\u2019-]{2,23}$/.test(t)) {
        return false;
      }
      return /[a-z]/.test(t);
    }
    // Multi-word path-like token (e.g. "src/my file"? keeps things simple: paths have no spaces).
    if (/^[\w.-]+(\/[\w.-]+)+$/.test(t)) {
      return false;
    }
    return true;
  }

  function inSkippedContext(el) {
    if (!el || !el.closest) {
      return true;
    }
    try {
      return !!el.closest(SKIP_SELECTOR);
    } catch (e) {
      return true;
    }
  }

  var lastStyleEl = null;
  var lastStyleVisible = false;

  function isVisible(el) {
    if (!el) {
      return false;
    }
    if (el === lastStyleEl) {
      return lastStyleVisible;
    }
    var visible = true;
    try {
      var style = window.getComputedStyle ? window.getComputedStyle(el) : null;
      if (style && (style.display === 'none' || style.visibility === 'hidden'
          || style.visibility === 'collapse' || style.opacity === '0')) {
        visible = false;
      }
      if (visible) {
        var rects = el.getClientRects ? el.getClientRects() : null;
        if (!rects || rects.length === 0) {
          visible = false;
        } else if (rects.length === 1 && rects[0].width <= 1 && rects[0].height <= 1) {
          visible = false;
        }
      }
    } catch (e) {
      visible = false;
    }
    lastStyleEl = el;
    lastStyleVisible = visible;
    return visible;
  }

  function eligibleTextNodes() {
    var result = [];
    if (!document.body) {
      return result;
    }
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
    var node;
    while ((node = walker.nextNode())) {
      var raw = node.nodeValue;
      if (!raw || !trim(raw)) {
        continue;
      }
      if (!shouldTranslate(raw)) {
        continue;
      }
      var parent = node.parentElement;
      if (!parent) {
        continue;
      }
      if (inSkippedContext(parent)) {
        continue;
      }
      if (!isVisible(parent)) {
        continue;
      }
      result.push(node);
    }
    return result;
  }

  function restoreInternal() {
    var restored = 0;
    for (var i = 0; i < state.entries.length; i++) {
      var group = state.entries[i];
      if (!group) {
        continue;
      }
      for (var j = 0; j < group.length; j++) {
        var item = group[j];
        try {
          item.node.nodeValue = item.raw;
          restored++;
        } catch (e) {
          // Node may have been removed by a page update; nothing to restore.
        }
      }
    }
    state.entries = [];
    state.translated = false;
    return restored;
  }

  function collect() {
    // Re-translating after a page update: restore originals first so the source stays English.
    restoreInternal();
    state.truncated = false;
    var map = Object.create(null);
    var segments = [];
    var totalChars = 0;
    var nodes = eligibleTextNodes();
    for (var i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      var raw = node.nodeValue;
      var match = raw.match(/^(\s*)([\s\S]*?)(\s*)$/);
      var core = match ? match[2] : trim(raw);
      if (!core) {
        continue;
      }
      var idx = map[core];
      if (typeof idx !== 'number') {
        if (segments.length >= MAX_SEGMENTS || totalChars + core.length > MAX_TOTAL_CHARS) {
          state.truncated = true;
          continue;
        }
        idx = segments.length;
        map[core] = idx;
        segments.push(core);
        state.entries.push([]);
        totalChars += core.length;
      }
      state.entries[idx].push({
        node: node,
        raw: raw,
        prefix: match ? match[1] : '',
        suffix: match ? match[3] : ''
      });
    }
    return JSON.stringify({ segments: segments, truncated: state.truncated });
  }

  function apply(translations) {
    if (typeof translations === 'string') {
      try {
        translations = JSON.parse(translations);
      } catch (e) {
        return 0;
      }
    }
    if (!translations || !translations.length || !state.entries.length) {
      return 0;
    }
    var applied = 0;
    var count = Math.min(state.entries.length, translations.length);
    for (var i = 0; i < count; i++) {
      var translated = translations[i];
      if (typeof translated !== 'string') {
        continue;
      }
      translated = trim(translated);
      if (!translated) {
        continue;
      }
      var group = state.entries[i];
      if (!group) {
        continue;
      }
      for (var j = 0; j < group.length; j++) {
        var item = group[j];
        try {
          item.node.nodeValue = item.prefix + translated + item.suffix;
          applied++;
        } catch (e) {
          // Ignore nodes removed mid-flight.
        }
      }
    }
    if (applied > 0) {
      state.translated = true;
      return 1;
    }
    return 0;
  }

  function restore() {
    return restoreInternal();
  }

  window.__gpTranslator = {
    collect: collect,
    apply: apply,
    restore: restore,
    isTranslated: function () { return state.translated; }
  };
})();