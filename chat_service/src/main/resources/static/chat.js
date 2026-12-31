(() => {
  'use strict';

  /**
   * Minimal dependency-free STOMP 1.2 client over native WebSocket.
   * Works completely offline with no external CDN scripts.
   */
  class MiniStompClient {
    constructor(wsUrl, headers, handlers) {
      this.wsUrl = wsUrl;
      this.headers = headers || {};
      this.handlers = handlers || {};
      this.ws = null;
      this.connected = false;
      this.buffer = '';
      this.subscriptions = new Map();
      this.subSeq = 0;
    }

    connect() {
      this.ws = new WebSocket(this.wsUrl, ['v12.stomp', 'v11.stomp', 'v10.stomp']);
      this.ws.onopen = () => {
        this.sendFrame('CONNECT', {
          'accept-version': '1.2,1.1',
          'heart-beat': '10000,10000',
          ...this.headers
        });
      };
      this.ws.onmessage = (event) => this.handleData(typeof event.data === 'string' ? event.data : '');
      this.ws.onerror = () => this.handlers.onError?.('WebSocket connection error');
      this.ws.onclose = (event) => {
        this.connected = false;
        this.handlers.onClose?.(event);
      };
    }

    sendFrame(command, headers = {}, body = '') {
      if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
        throw new Error('WebSocket is not open');
      }
      const lines = [command];
      for (const [key, value] of Object.entries(headers)) {
        if (value !== undefined && value !== null) {
          lines.push(`${escapeHeader(key)}:${escapeHeader(String(value))}`);
        }
      }
      if (body && headers['content-length'] === undefined) {
        lines.push(`content-length:${new TextEncoder().encode(body).length}`);
      }
      lines.push('', body);
      this.ws.send(`${lines.join('\n')}\0`);
    }

    subscribe(destination, callback) {
      const id = `sub-${++this.subSeq}`;
      this.subscriptions.set(id, callback);
      this.sendFrame('SUBSCRIBE', { id, destination });
      return () => {
        this.subscriptions.delete(id);
        if (this.connected) {
          try { this.sendFrame('UNSUBSCRIBE', { id }); } catch (_) {}
        }
      };
    }

    send(destination, bodyObj) {
      this.sendFrame('SEND', {
        destination,
        'content-type': 'application/json'
      }, JSON.stringify(bodyObj));
    }

    disconnect() {
      this.connected = false;
      this.subscriptions.clear();
      if (this.ws) {
        try {
          if (this.ws.readyState === WebSocket.OPEN) {
            this.sendFrame('DISCONNECT', {});
          }
          this.ws.close(1000, 'Client disconnect');
        } catch (_) {}
        this.ws = null;
      }
    }

    handleData(chunk) {
      this.buffer += chunk;
      // Ignore pure heartbeat newlines
      while (true) {
        const nullIdx = this.buffer.indexOf('\0');
        if (nullIdx === -1) break;
        const rawFrame = this.buffer.slice(0, nullIdx).replace(/^\r?\n+/, '');
        this.buffer = this.buffer.slice(nullIdx + 1);
        if (!rawFrame) continue;
        this.dispatchFrame(parseFrame(rawFrame));
      }
    }

    dispatchFrame(frame) {
      if (frame.command === 'CONNECTED') {
        this.connected = true;
        this.handlers.onConnect?.(frame);
      } else if (frame.command === 'MESSAGE') {
        const subId = frame.headers.subscription;
        const cb = this.subscriptions.get(subId);
        cb?.(frame);
      } else if (frame.command === 'ERROR') {
        this.handlers.onStompError?.(frame);
      }
    }
  }

  function escapeHeader(value) {
    return value.replace(/\\/g, '\\\\').replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/:/g, '\\c');
  }

  function unescapeHeader(value) {
    return value.replace(/\\r/g, '\r').replace(/\\n/g, '\n').replace(/\\c/g, ':').replace(/\\\\/g, '\\');
  }

  function parseFrame(raw) {
    const normalized = raw.replace(/\r\n/g, '\n');
    const divider = normalized.indexOf('\n\n');
    const head = divider === -1 ? normalized : normalized.slice(0, divider);
    const body = divider === -1 ? '' : normalized.slice(divider + 2);
    const lines = head.split('\n');
    const command = lines[0]?.trim() || '';
    const headers = {};
    for (let i = 1; i < lines.length; i += 1) {
      const colon = lines[i].indexOf(':');
      if (colon > 0) {
        headers[unescapeHeader(lines[i].slice(0, colon))] = unescapeHeader(lines[i].slice(colon + 1));
      }
    }
    return { command, headers, body };
  }

  // ---- UI state ----
  const $ = (id) => document.getElementById(id);
  const el = {
    apiBase: $('apiBase'),
    groupId: $('groupId'),
    loginEmail: $('loginEmail'),
    loginPassword: $('loginPassword'),
    loginBtn: $('loginBtn'),
    token: $('token'),
    identityPreview: $('identityPreview'),
    connectBtn: $('connectBtn'),
    disconnectBtn: $('disconnectBtn'),
    goOfflineBtn: $('goOfflineBtn'),
    reconnectSyncBtn: $('reconnectSyncBtn'),
    loadOlderBtn: $('loadOlderBtn'),
    refreshBtn: $('refreshBtn'),
    statusDot: $('statusDot'),
    statusBadge: $('statusBadge'),
    chatTitle: $('chatTitle'),
    chatSubtitle: $('chatSubtitle'),
    errorBanner: $('errorBanner'),
    errorText: $('errorText'),
    dismissErrorBtn: $('dismissErrorBtn'),
    infoBanner: $('infoBanner'),
    infoText: $('infoText'),
    messagesContainer: $('messagesContainer'),
    emptyState: $('emptyState'),
    sendForm: $('sendForm'),
    messageInput: $('messageInput'),
    sendBtn: $('sendBtn'),
    scrollBottomBtn: $('scrollBottomBtn'),
    clearViewBtn: $('clearViewBtn'),
    eventLog: $('eventLog'),
    metricOldest: $('metricOldest'),
    metricNewest: $('metricNewest'),
    metricCount: $('metricCount'),
    metricDeduped: $('metricDeduped')
  };

  const state = {
    client: null,
    groupId: '',
    apiBase: '',
    token: '',
    refreshToken: '',
    refreshPromise: null,
    ownUserId: '',
    ownName: '',
    messagesById: new Map(), // numeric id -> message object
    oldestId: null,
    newestId: null,
    hasOlder: false,
    dedupedCount: 0,
    syncing: false,
    bufferedLiveFrames: [],
    simulatedOffline: false,
    pageLimit: 20
  };

  // Restore last non-secret fields per tab
  try {
    const savedBase = sessionStorage.getItem('circleup.apiBase');
    const savedGroup = sessionStorage.getItem('circleup.groupId');
    if (savedBase) el.apiBase.value = savedBase;
    if (savedGroup) el.groupId.value = savedGroup;
  } catch (_) {}

  function log(msg, level = '') {
    const line = document.createElement('div');
    if (level === 'err') line.className = 'log-err';
    if (level === 'ok') line.className = 'log-ok';
    line.textContent = `[${new Date().toLocaleTimeString()}] ${msg}`;
    el.eventLog.appendChild(line);
    el.eventLog.scrollTop = el.eventLog.scrollHeight;
  }

  function showError(msg) {
    el.errorText.textContent = msg || '';
    el.errorBanner.classList.toggle('visible', Boolean(msg));
    if (msg) log(msg, 'err');
  }

  function showInfo(msg) {
    el.infoText.textContent = msg || '';
    el.infoBanner.classList.toggle('visible', Boolean(msg));
  }

  function setStatus(status, detail) {
    el.statusBadge.textContent = status;
    el.statusDot.className = 'brand-dot';
    if (status === 'Online') el.statusDot.classList.add('online');
    else if (status === 'Connecting') el.statusDot.classList.add('connecting');
    else if (status === 'Simulated Offline') el.statusDot.classList.add('offline');
    if (detail) el.chatSubtitle.textContent = detail;

    const online = status === 'Online';
    el.connectBtn.disabled = online || status === 'Connecting';
    el.disconnectBtn.disabled = !online && !state.simulatedOffline;
    el.goOfflineBtn.disabled = !online;
    el.reconnectSyncBtn.disabled = !state.simulatedOffline && !(status === 'Offline' && state.groupId && state.token);
    el.loadOlderBtn.disabled = !state.groupId || !state.token || !state.hasOlder;
    el.refreshBtn.disabled = !state.groupId || !state.token || state.newestId === null;
    el.messageInput.disabled = !online;
    el.sendBtn.disabled = !online || !el.messageInput.value.trim();
  }

  function normalizeBase(raw) {
    return (raw || '').trim().replace(/\/+$/, '');
  }

  function decodeJwtClaims(token) {
    try {
      const part = token.split('.')[1];
      if (!part) return {};
      const json = atob(part.replace(/-/g, '+').replace(/_/g, '/'));
      return JSON.parse(json);
    } catch (_) {
      return {};
    }
  }

  function updateIdentityPreview() {
    const token = el.token.value.trim();
    if (!token) {
      el.identityPreview.textContent = 'Not signed in';
      return;
    }
    const claims = decodeJwtClaims(token);
    const name = claims.name || claims.sub || 'unknown';
    const uid = claims.userId || '(no userId claim)';
    el.identityPreview.textContent = `User: ${name} • ID: ${String(uid).slice(0, 8)}…`;
  }

  function updateMetrics() {
    el.metricOldest.textContent = state.oldestId ?? '—';
    el.metricNewest.textContent = state.newestId ?? '—';
    el.metricCount.textContent = String(state.messagesById.size);
    el.metricDeduped.textContent = String(state.dedupedCount);
    el.loadOlderBtn.disabled = !state.groupId || !state.token || !state.hasOlder;
    el.refreshBtn.disabled = !state.groupId || !state.token || state.newestId === null;
  }

  function upsertMessage(msg) {
    if (!msg || msg.id === undefined || msg.id === null) return false;
    const id = Number(msg.id);
    if (Number.isNaN(id)) return false;
    if (state.messagesById.has(id)) {
      const existing = state.messagesById.get(id);
      // Preserve myVote if a broadcast update lacks it
      if (msg.poll && !msg.poll.myVote && existing.poll?.myVote) {
        msg = { ...msg, poll: { ...msg.poll, myVote: existing.poll.myVote } };
      }
      state.messagesById.set(id, msg);
      state.dedupedCount += 1;
      return false;
    }
    state.messagesById.set(id, msg);
    if (state.oldestId === null || id < state.oldestId) state.oldestId = id;
    if (state.newestId === null || id > state.newestId) state.newestId = id;
    return true;
  }

  function applyPollUpdate(event) {
    if (!event || !event.eventId) return;
    let matched = false;
    for (const [id, msg] of state.messagesById.entries()) {
      if (msg.messageType === 'EVENT_POLL' && msg.poll?.eventId === event.eventId) {
        const updatedPoll = {
          ...msg.poll,
          title: event.title || msg.poll.title,
          location: event.location || msg.poll.location,
          startDateTime: event.startDateTime || msg.poll.startDateTime,
          endDateTime: event.endDateTime || msg.poll.endDateTime,
          eventStatus: event.eventStatus || msg.poll.eventStatus,
          counts: event.counts || msg.poll.counts
        };
        state.messagesById.set(id, { ...msg, poll: updatedPoll });
        matched = true;
      }
    }
    if (matched) {
      renderMessages(false);
      log(`Poll updated for event ${String(event.eventId).slice(0, 8)}…`, 'ok');
    }
  }

  function renderMessages(scrollToBottom = true) {
    const stickToBottom = scrollToBottom ||
      (el.messagesContainer.scrollHeight - el.messagesContainer.scrollTop - el.messagesContainer.clientHeight < 90);
    const prevScrollHeight = el.messagesContainer.scrollHeight;
    const prevScrollTop = el.messagesContainer.scrollTop;

    const sorted = Array.from(state.messagesById.values()).sort((a, b) => Number(a.id) - Number(b.id));
    el.messagesContainer.replaceChildren();

    if (sorted.length === 0) {
      el.messagesContainer.appendChild(el.emptyState);
      updateMetrics();
      return;
    }

    if (state.hasOlder) {
      const wrap = document.createElement('div');
      wrap.className = 'load-older-wrap';
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'secondary';
      btn.textContent = `Load older messages (before #${state.oldestId})`;
      btn.addEventListener('click', loadOlder);
      wrap.appendChild(btn);
      el.messagesContainer.appendChild(wrap);
    }

    for (const msg of sorted) {
      el.messagesContainer.appendChild(buildMessageElement(msg));
    }

    updateMetrics();
    if (stickToBottom) {
      el.messagesContainer.scrollTop = el.messagesContainer.scrollHeight;
    } else {
      const diff = el.messagesContainer.scrollHeight - prevScrollHeight;
      el.messagesContainer.scrollTop = prevScrollTop + diff;
    }
  }

  function buildMessageElement(msg) {
    const isSelf = state.ownUserId && String(msg.senderId) === state.ownUserId;
    const isPoll = msg.messageType === 'EVENT_POLL' && msg.poll;

    const row = document.createElement('div');
    row.className = `msg-row ${isSelf ? 'self' : 'other'}`;

    const bubble = document.createElement('article');
    bubble.className = `bubble${isPoll ? ' poll' : ''}`;

    const head = document.createElement('div');
    head.className = 'msg-head';
    const sender = document.createElement('span');
    sender.className = 'msg-sender';
    sender.textContent = isSelf ? `${msg.senderUsername || 'You'} (You)` : (msg.senderUsername || String(msg.senderId).slice(0, 8));
    const seq = document.createElement('span');
    seq.className = 'msg-seq';
    seq.textContent = `#${msg.id}`;
    head.append(sender, seq);
    bubble.appendChild(head);

    if (isPoll) {
      bubble.appendChild(buildPollContent(msg.poll));
    } else {
      const body = document.createElement('div');
      body.className = 'msg-body';
      body.textContent = msg.content || '';
      bubble.appendChild(body);
    }

    const foot = document.createElement('div');
    foot.className = 'msg-foot';
    const typeBadge = document.createElement('span');
    typeBadge.className = `badge${isPoll ? ' poll' : ''}`;
    typeBadge.textContent = msg.messageType || 'TEXT';
    const time = document.createElement('span');
    time.textContent = msg.createdAt ? new Date(msg.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' }) : '';
    foot.append(typeBadge, time);
    bubble.appendChild(foot);

    row.appendChild(bubble);
    return row;
  }

  function buildPollContent(poll) {
    const wrap = document.createElement('div');

    const title = document.createElement('div');
    title.className = 'msg-body';
    title.style.fontWeight = '700';
    title.textContent = `📊 ${poll.title || 'Event Poll'}`;
    wrap.appendChild(title);

    const meta = document.createElement('div');
    meta.className = 'poll-meta';
    if (poll.location) {
      const loc = document.createElement('span');
      loc.textContent = `📍 ${poll.location}`;
      meta.appendChild(loc);
    }
    if (poll.startDateTime) {
      const when = document.createElement('span');
      when.textContent = `🗓 ${poll.startDateTime}`;
      meta.appendChild(when);
    }
    if (poll.eventStatus === 'CANCELLED') {
      const badge = document.createElement('span');
      badge.className = 'badge cancelled';
      badge.textContent = 'CANCELLED';
      meta.appendChild(badge);
    }
    wrap.appendChild(meta);

    const counts = poll.counts || { yes: 0, no: 0, maybe: 0, total: 0 };
    const total = Number(counts.total || (counts.yes + counts.no + counts.maybe) || 0);
    const options = document.createElement('div');
    options.className = 'poll-options';

    for (const [key, label, value] of [
      ['YES', 'Yes', Number(counts.yes || 0)],
      ['NO', 'No', Number(counts.no || 0)],
      ['MAYBE', 'Maybe', Number(counts.maybe || 0)]
    ]) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `poll-btn${poll.myVote === key ? ' selected' : ''}`;
      btn.disabled = poll.eventStatus === 'CANCELLED';

      const pct = total > 0 ? Math.round((value / total) * 100) : 0;
      const bar = document.createElement('div');
      bar.className = `poll-bar ${key}`;
      bar.style.width = `${pct}%`;

      const left = document.createElement('span');
      left.textContent = `${poll.myVote === key ? '✓ ' : ''}${label}`;
      const right = document.createElement('span');
      right.textContent = `${value} (${pct}%)`;

      btn.append(bar, left, right);
      btn.addEventListener('click', () => castVote(poll.eventId, key));
      options.appendChild(btn);
    }
    wrap.appendChild(options);

    const totalEl = document.createElement('div');
    totalEl.className = 'poll-total';
    totalEl.textContent = `${total} total vote${total === 1 ? '' : 's'}${poll.myVote ? ` • Your vote: ${poll.myVote}` : ''}`;
    wrap.appendChild(totalEl);

    return wrap;
  }

  async function refreshAccessToken() {
    if (!state.refreshToken || !state.apiBase) {
      return false;
    }
    if (state.refreshPromise) {
      return state.refreshPromise;
    }
    state.refreshPromise = (async () => {
      try {
        const res = await fetch(`${state.apiBase}/users/refresh`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ refreshToken: state.refreshToken })
        });
        if (!res.ok) {
          state.refreshToken = '';
          return false;
        }
        const data = await res.json();
        if (!data.accessToken || !data.refreshToken) {
          state.refreshToken = '';
          return false;
        }
        state.token = data.accessToken;
        state.refreshToken = data.refreshToken;
        el.token.value = data.accessToken;
        updateIdentityPreview();
        return true;
      } catch (_) {
        return false;
      } finally {
        state.refreshPromise = null;
      }
    })();
    return state.refreshPromise;
  }

  async function apiFetch(path, options = {}, retried = false) {
    const res = await fetch(`${state.apiBase}${path}`, {
      ...options,
      headers: {
        Authorization: `Bearer ${state.token}`,
        'Content-Type': 'application/json',
        ...(options.headers || {})
      }
    });
    if (res.status === 401 && !retried && state.refreshToken) {
      const refreshed = await refreshAccessToken();
      if (refreshed) {
        return apiFetch(path, options, true);
      }
    }
    if (!res.ok) {
      let detail = `HTTP ${res.status}`;
      try {
        const body = await res.json();
        detail = body.detail || body.message || detail;
      } catch (_) {}
      throw new Error(detail);
    }
    return res.json();
  }

  async function fetchPage(params = {}) {
    const qs = new URLSearchParams();
    qs.set('limit', String(params.limit || state.pageLimit));
    if (params.afterId !== undefined && params.afterId !== null) qs.set('afterId', String(params.afterId));
    if (params.beforeId !== undefined && params.beforeId !== null) qs.set('beforeId', String(params.beforeId));
    return apiFetch(`/groups/${encodeURIComponent(state.groupId)}/messages?${qs.toString()}`);
  }

  async function loadInitialHistory() {
    state.syncing = true;
    state.bufferedLiveFrames = [];
    try {
      const page = await fetchPage({ limit: state.pageLimit });
      state.hasOlder = Boolean(page.hasMore);
      let added = 0;
      for (const msg of (page.messages || [])) {
        if (upsertMessage(msg)) added += 1;
      }
      flushBufferedLiveFrames();
      renderMessages(true);
      log(`Loaded initial history: ${added} message(s), hasMore=${state.hasOlder}`, 'ok');
    } catch (err) {
      showError(`History load failed: ${err.message}`);
    } finally {
      state.syncing = false;
    }
  }

  async function syncMissedMessages() {
    if (state.newestId === null) {
      return loadInitialHistory();
    }
    state.syncing = true;
    state.bufferedLiveFrames = [];
    let cursor = state.newestId;
    let totalAdded = 0;
    try {
      while (true) {
        const page = await fetchPage({ afterId: cursor, limit: 50 });
        const list = page.messages || [];
        for (const msg of list) {
          if (upsertMessage(msg)) totalAdded += 1;
        }
        if (!page.hasMore || list.length === 0) break;
        cursor = Number(page.newestId ?? list[list.length - 1].id);
      }
      flushBufferedLiveFrames();
      renderMessages(true);
      showInfo(`Synced ${totalAdded} missed message(s) after #${cursor === state.newestId ? state.newestId : cursor}`);
      log(`Catch-up sync complete: +${totalAdded} message(s)`, 'ok');
    } catch (err) {
      showError(`Catch-up sync failed: ${err.message}`);
    } finally {
      state.syncing = false;
    }
  }

  async function loadOlder() {
    if (state.oldestId === null || !state.hasOlder) return;
    try {
      const page = await fetchPage({ beforeId: state.oldestId, limit: state.pageLimit });
      state.hasOlder = Boolean(page.hasMore);
      let added = 0;
      for (const msg of (page.messages || [])) {
        if (upsertMessage(msg)) added += 1;
      }
      renderMessages(false);
      log(`Loaded ${added} older message(s), oldest=#${state.oldestId}`, 'ok');
    } catch (err) {
      showError(`Load older failed: ${err.message}`);
    }
  }

  function handleIncomingFrame(rawBody) {
    try {
      const payload = JSON.parse(rawBody);
      if (state.syncing) {
        state.bufferedLiveFrames.push(payload);
        return;
      }
      processPayload(payload);
    } catch (err) {
      showError('Received unreadable STOMP message frame');
    }
  }

  function processPayload(payload) {
    if (payload.type === 'POLL_UPDATED') {
      applyPollUpdate(payload);
      return;
    }
    const added = upsertMessage(payload);
    renderMessages(true);
    if (added) log(`Received #${payload.id} (${payload.messageType}) from ${payload.senderUsername}`);
  }

  function flushBufferedLiveFrames() {
    const queued = state.bufferedLiveFrames;
    state.bufferedLiveFrames = [];
    for (const payload of queued) {
      processPayload(payload);
    }
  }

  async function castVote(eventId, vote) {
    showError('');
    try {
      if (state.client?.connected) {
        // Optimistically remember own vote; server broadcasts updated counts via POLL_UPDATED
        state.client.send(`/app/groups/${state.groupId}/polls/${eventId}/vote`, { vote });
        for (const [id, msg] of state.messagesById.entries()) {
          if (msg.messageType === 'EVENT_POLL' && msg.poll?.eventId === eventId) {
            state.messagesById.set(id, { ...msg, poll: { ...msg.poll, myVote: vote } });
          }
        }
        renderMessages(false);
        log(`Sent STOMP vote ${vote} for event ${String(eventId).slice(0, 8)}…`, 'ok');
      } else {
        const updatedPoll = await apiFetch(
          `/groups/${encodeURIComponent(state.groupId)}/polls/${encodeURIComponent(eventId)}/vote`,
          { method: 'PUT', body: JSON.stringify({ vote }) });
        for (const [id, msg] of state.messagesById.entries()) {
          if (msg.messageType === 'EVENT_POLL' && msg.poll?.eventId === eventId) {
            state.messagesById.set(id, { ...msg, poll: updatedPoll });
          }
        }
        renderMessages(false);
        log(`Saved REST vote ${vote} for event ${String(eventId).slice(0, 8)}…`, 'ok');
      }
    } catch (err) {
      showError(`Vote failed: ${err.message}`);
    }
  }

  function connect(isReconnectSync = false) {
    showError('');
    showInfo('');
    const base = normalizeBase(el.apiBase.value);
    const groupId = el.groupId.value.trim();
    const token = el.token.value.trim();
    if (!base || !groupId || !token) {
      showError('Please fill in API Base URL, Group UUID, and JWT Token.');
      return;
    }

    try {
      sessionStorage.setItem('circleup.apiBase', base);
      sessionStorage.setItem('circleup.groupId', groupId);
    } catch (_) {}

    const claims = decodeJwtClaims(token);
    const changedContext = state.groupId !== groupId || state.apiBase !== base || state.ownUserId !== String(claims.userId || '');
    state.apiBase = base;
    state.groupId = groupId;
    state.token = token;
    state.ownUserId = String(claims.userId || '');
    state.ownName = claims.name || claims.sub || 'You';
    state.simulatedOffline = false;

    if (changedContext && !isReconnectSync) {
      state.messagesById.clear();
      state.oldestId = null;
      state.newestId = null;
      state.hasOlder = false;
      state.dedupedCount = 0;
      renderMessages(true);
    }

    el.chatTitle.textContent = `Group ${groupId.slice(0, 8)}…`;
    setStatus('Connecting', `Opening WebSocket to ${base}/chat/ws`);
    const wsUrl = `${base.replace(/^http:/i, 'ws:').replace(/^https:/i, 'wss:')}/chat/ws`;

    state.client?.disconnect();
    state.client = new MiniStompClient(wsUrl, { Authorization: `Bearer ${token}` }, {
      onConnect: () => {
        state.client.subscribe(`/topic/groups/${groupId}`, (frame) => handleIncomingFrame(frame.body));
        state.client.subscribe('/user/queue/errors', (frame) => {
          try {
            const err = JSON.parse(frame.body);
            showError(err.message || err.code || 'STOMP request rejected');
          } catch (_) {
            showError(frame.body || 'STOMP request rejected');
          }
        });
        setStatus('Online', `Connected as ${state.ownName}`);
        log(`Connected & subscribed to /topic/groups/${groupId}`, 'ok');
        if (isReconnectSync && state.newestId !== null) {
          syncMissedMessages();
        } else {
          loadInitialHistory();
        }
      },
      onStompError: (frame) => {
        const msg = frame.headers.message || frame.body || 'Authentication or group membership rejected';
        showError(`STOMP error: ${msg}`);
        state.client?.disconnect();
        setStatus('Offline', 'Rejected by server');
      },
      onError: (msg) => {
        showError(`${msg}. Is the API gateway / chat-service running?`);
      },
      onClose: (event) => {
        if (!state.simulatedOffline) {
          const reason = event?.code === 1008 ? 'Group access revoked / unauthorized' : `Closed (code ${event?.code ?? '?'})`;
          setStatus('Offline', reason);
          log(`WebSocket closed: ${reason}`);
        }
      }
    });
    state.client.connect();
  }

  function disconnect(simulateOffline = false) {
    state.simulatedOffline = simulateOffline;
    state.client?.disconnect();
    state.client = null;
    if (simulateOffline) {
      setStatus('Simulated Offline', `Offline since message #${state.newestId ?? '—'} — click Reconnect & Sync to catch up`);
      showInfo('Simulated offline mode active. Send messages from another tab, then click "Reconnect & Sync".');
      log('Simulated offline (kept cursor at #' + (state.newestId ?? '—') + ')');
    } else {
      setStatus('Offline', 'Disconnected');
      log('Disconnected');
    }
  }

  async function loginViaGateway() {
    showError('');
    const base = normalizeBase(el.apiBase.value);
    const email = el.loginEmail.value.trim();
    const password = el.loginPassword.value;
    if (!base || !email || !password) {
      showError('Enter API Base URL, email, and password to log in.');
      return;
    }
    try {
      const res = await fetch(`${base}/users/login`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password })
      });
      if (!res.ok) throw new Error(`Login failed (HTTP ${res.status})`);
      const data = await res.json();
      const token = data.accessToken;
      if (!token) throw new Error('Login response did not include an accessToken');
      el.token.value = token;
      state.refreshToken = data.refreshToken || '';
      updateIdentityPreview();
      log(`Logged in as ${email}`, 'ok');
    } catch (err) {
      showError(`Login failed: ${err.message}`);
    }
  }

  el.loginBtn.addEventListener('click', loginViaGateway);
  el.token.addEventListener('input', updateIdentityPreview);
  el.connectBtn.addEventListener('click', () => connect(false));
  el.disconnectBtn.addEventListener('click', () => disconnect(false));
  el.goOfflineBtn.addEventListener('click', () => disconnect(true));
  el.reconnectSyncBtn.addEventListener('click', () => connect(true));
  el.loadOlderBtn.addEventListener('click', loadOlder);
  el.refreshBtn.addEventListener('click', syncMissedMessages);
  el.dismissErrorBtn.addEventListener('click', () => showError(''));
  el.scrollBottomBtn.addEventListener('click', () => {
    el.messagesContainer.scrollTop = el.messagesContainer.scrollHeight;
  });
  el.clearViewBtn.addEventListener('click', () => {
    state.messagesById.clear();
    state.oldestId = null;
    state.newestId = null;
    state.hasOlder = false;
    state.dedupedCount = 0;
    renderMessages(true);
  });
  el.messageInput.addEventListener('input', () => {
    el.sendBtn.disabled = !state.client?.connected || !el.messageInput.value.trim();
  });
  el.sendForm.addEventListener('submit', (event) => {
    event.preventDefault();
    const content = el.messageInput.value;
    if (!content.trim() || !state.client?.connected) return;
    try {
      state.client.send(`/app/groups/${state.groupId}/chat.send`, { content });
      el.messageInput.value = '';
      el.sendBtn.disabled = true;
      el.messageInput.focus();
    } catch (err) {
      showError(`Send failed: ${err.message}`);
    }
  });

  updateIdentityPreview();
  setStatus('Offline', 'Enter Group UUID + JWT and click Connect');
})();
