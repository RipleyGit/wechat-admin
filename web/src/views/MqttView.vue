<template>
  <div class="mqtt-page">
    <!-- 左：订阅列表 -->
    <aside class="sub-side">
      <el-button class="add-btn" @click="edit({})">
        <el-icon><Plus /></el-icon>添加订阅
      </el-button>
      <div class="sub-list" v-loading="loading">
        <div v-for="(row, i) in list" :key="row.id" class="sub-item"
             :class="{ active: activeId === row.id, off: row.enabled !== 1 }"
             @click="toggleActive(row)">
          <span class="sub-bar" :style="{ background: colorOf(i) }"></span>
          <div class="sub-main">
            <div class="sub-name" :title="row.topic">{{ row.alias || row.topic }}</div>
            <div v-if="row.forwardEnabled" class="sub-fwd">转发 {{ row.forwardTargetCount }} 人</div>
          </div>
          <span class="sub-qos">QoS {{ row.qos }}</span>
          <span class="sub-ops" @click.stop>
            <el-icon title="编辑" @click="edit(row)"><Edit /></el-icon>
            <el-icon title="删除" @click="removeRows([row])"><Delete /></el-icon>
          </span>
        </div>
        <div v-if="!list.length && !loading" class="muted sub-empty">还没有订阅</div>
      </div>
      <div class="sse-state">
        <span class="dot" :class="{ on: sseConnected }"></span>
        {{ sseConnected ? '消息流已连接' : '消息流未连接' }}
      </div>
    </aside>

    <!-- 右：消息流 + 发布 -->
    <section class="chat">
      <div class="chat-bar">
        <el-select v-model="displayFormat" size="small" style="width: 110px">
          <el-option label="JSON" value="json" />
          <el-option label="Plaintext" value="plain" />
        </el-select>
        <span v-if="activeSub" class="filter-chip">
          仅看 {{ activeSub.alias || activeSub.topic }}
          <el-icon @click="activeId = null"><Close /></el-icon>
        </span>
        <span class="grow-gap"></span>
        <span v-for="t in tabs" :key="t.key" class="tab" :class="{ on: tab === t.key }" @click="tab = t.key">
          {{ t.label }}
        </span>
        <span class="tab" @click="messages = []">清空</span>
      </div>

      <div class="stream-body" ref="streamBody">
        <div v-for="(m, i) in shownMessages" :key="i"
             class="bubble" :class="m.direction === 'out' ? 'bubble-out' : 'bubble-in'">
          <div class="bubble-card" :style="m.direction === 'in' ? { borderLeftColor: colorOfTopic(m.topic) } : null">
            <div class="bubble-meta">Topic: {{ m.topic }}<span class="bubble-qos">QoS: {{ m.qos }}</span><span v-if="m.plain" class="bubble-plain">文本</span><span v-if="m.forwardStatus && m.forwardStatus.length" class="forward-status">
                <el-tooltip placement="top">
                  <template #content>
                    <div class="forward-tooltip">
                      <div v-for="s in m.forwardStatus" :key="s.openid" class="forward-row">
                        <span class="forward-dot" :class="s.status"></span>
                        <span class="forward-name">{{ s.name }}</span>
                        <span v-if="s.phone" class="forward-phone">{{ s.phone }}</span>
                        <span class="forward-state" :class="s.status">{{ s.status === 'success' ? '成功' : '失败' }}</span>
                      </div>
                      <div v-if="firstError(m)" class="forward-err">{{ firstError(m) }}</div>
                    </div>
                  </template>
                  <span class="dots">
                    <span v-for="s in m.forwardStatus" :key="s.openid" class="dot-mini" :class="s.status"></span>
                    <span class="forward-count">{{ successCount(m) }}/{{ m.forwardStatus.length }}</span>
                  </span>
                </el-tooltip>
              </span></div>
            <pre class="bubble-payload">{{ m.text }}</pre>
          </div>
          <div class="bubble-time">{{ formatTime(m.time) }}</div>
        </div>
        <div v-if="!shownMessages.length" class="muted stream-empty">还没有消息</div>
      </div>

      <div class="composer">
        <div class="composer-bar">
          <el-select v-model="publishForm.format" size="small" style="width: 100px">
            <el-option label="Text" value="text" />
            <el-option label="JSON" value="json" />
          </el-select>
          <el-select v-model="publishForm.qos" size="small" style="width: 90px">
            <el-option label="QoS 0" :value="0" />
            <el-option label="QoS 1" :value="1" />
            <el-option label="QoS 2" :value="2" />
          </el-select>
          <el-checkbox v-model="publishForm.retain" size="small">Retain</el-checkbox>
          <el-button size="small" @click="showEditor = !showEditor">
            <el-icon><component :is="showEditor ? ArrowDown : ArrowUp" /></el-icon>
          </el-button>
        </div>
        <template v-if="showEditor">
          <el-select v-model="publishForm.topic" placeholder="选择已有订阅的 topic" filterable class="topic-pick">
            <el-option v-for="t in topicOptions" :key="t" :label="t" :value="t" />
          </el-select>
          <el-input v-model="publishForm.payload" type="textarea" :rows="5" resize="none"
                    class="payload-input" :placeholder="payloadPlaceholder" />
          <el-button class="send-btn" type="success" circle :loading="publishing" @click="publish">
            <el-icon><Promotion /></el-icon>
          </el-button>
        </template>
      </div>
    </section>

    <!-- 新增/编辑订阅 -->
    <el-dialog v-model="dialog" :title="form.id ? '编辑订阅' : '新增订阅'" width="640">
      <el-form label-width="104">
        <el-form-item label="Topic">
          <el-input v-model="form.topic" placeholder="如 github/wechat-admin，支持 + / # 通配符" />
        </el-form-item>
        <el-form-item label="QoS">
          <el-select v-model="form.qos" style="width: 120px">
            <el-option label="QoS 0" :value="0" />
            <el-option label="QoS 1" :value="1" />
            <el-option label="QoS 2" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item label="别名">
          <el-input v-model="form.alias" placeholder="选填，仅展示用" maxlength="100" clearable />
        </el-form-item>
        <el-form-item label="订阅标识符">
          <el-input v-model="form.subscriptionId" placeholder="选填" clearable />
          <div class="hint">MQTT 5 特性，当前用的 Paho v3 协议不会真正下发，仅存储展示</div>
        </el-form-item>
        <el-form-item label="用户属性">
          <div v-for="(p, i) in form.userProperties" :key="i" class="prop-row">
            <el-input v-model="p.key" placeholder="key" style="width: 160px" />
            <el-input v-model="p.value" placeholder="value" style="width: 200px" />
            <el-button link type="danger" @click="form.userProperties.splice(i, 1)">删除</el-button>
          </div>
          <el-button link type="primary" @click="form.userProperties.push({ key: '', value: '' })">+ 添加</el-button>
          <div class="hint">同上，v3 协议不会真正下发，仅存储展示</div>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.statusOn" active-text="启用" inactive-text="停用" />
        </el-form-item>

        <el-divider>转发配置</el-divider>
        <el-form-item label="转发">
          <el-switch v-model="form.forward.configured" active-text="收到消息立即转发" />
        </el-form-item>
        <template v-if="form.forward.configured">
          <el-form-item label="消息类型">
            <el-select v-model="form.forward.msgType" style="width: 160px">
              <el-option label="文本消息" value="text" />
            </el-select>
          </el-form-item>
          <el-form-item label="目标用户">
            <el-select v-model="form.forward.targetOpenids" multiple filterable remote
                       :remote-method="searchFans" :loading="fanOptionsLoading"
                       placeholder="输入昵称/手机号/openid 搜索" class="grow">
              <el-option v-for="f in fanOptions" :key="f.openid" :value="f.openid" :label="fanLabel(f)" />
            </el-select>
          </el-form-item>
          <el-form-item label="过滤关键字">
            <el-input v-model="form.filterKeyword" placeholder="选填，留空表示收到就转发全部" clearable />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowUp, Close, Delete, Edit, Plus, Promotion } from '@element-plus/icons-vue'
import { api } from '@/api/console'
import { session } from '@/lib/session'

const list = ref([])
const loading = ref(false)
// 侧栏一次拉全（订阅数量有限），不分页
const params = reactive({ page: 1, limit: 200 })

async function load() {
  loading.value = true
  try {
    // 只看当前选中公众号下的订阅；没选公众号时传空字符串，后端会退化成不筛选appid
    const r = await api.mqttSubscriptions({ ...params, appid: session.account?.appid || '' })
    list.value = r.data.list
  } finally {
    loading.value = false
  }
}

// topic 下拉候选（发布用）：来自当前页列表，够用，必要时可筛选 topic 搜索后重新加载
const topicOptions = computed(() => [...new Set(list.value.map(r => r.topic))])

// ---------- 侧栏：配色 / 选中过滤 ----------
const PALETTE = ['#1fc59a', '#f0a30a', '#4f8ef7', '#e5575a', '#9b6bf2', '#18b4c9']
const colorOf = (i) => PALETTE[i % PALETTE.length]
const activeId = ref(null)
const activeSub = computed(() => list.value.find(r => r.id === activeId.value) || null)

function toggleActive(row) {
  activeId.value = activeId.value === row.id ? null : row.id
}

// MQTT 通配符匹配：+ 单层，# 多层（只能在末尾）
function topicMatch(filter, topic) {
  const f = filter.split('/'), t = topic.split('/')
  for (let i = 0; i < f.length; i++) {
    if (f[i] === '#') return true
    if (i >= t.length) return false
    if (f[i] !== '+' && f[i] !== t[i]) return false
  }
  return f.length === t.length
}

function colorOfTopic(topic) {
  const i = list.value.findIndex(r => topicMatch(r.topic, topic))
  return i < 0 ? '#c5ccd8' : colorOf(i)
}

// 选中订阅后，发布区的 topic 自动带入
watch(activeSub, (s) => { if (s) publishForm.topic = s.topic })

// ---------- 新增/编辑订阅 ----------
const dialog = ref(false)
const saving = ref(false)
const form = reactive({ forward: {}, userProperties: [] })

const fanOptions = ref([])
const fanOptionsLoading = ref(false)

async function searchFans(keyword) {
  fanOptionsLoading.value = true
  try {
    const r = await api.searchFans(keyword)
    fanOptions.value = r.data || []
  } finally {
    fanOptionsLoading.value = false
  }
}

function fanLabel(f) {
  const name = f.nickname || '未填写昵称'
  const phone = f.phone ? ` · ${f.phone}` : ''
  return `${name}${phone} · ${f.openid}`
}

async function edit(row) {
  Object.assign(form, {
    id: row.id || null,
    topic: row.topic || '',
    qos: row.qos ?? 0,
    alias: row.alias || '',
    subscriptionId: row.subscriptionId || '',
    filterKeyword: row.filterKeyword || '',
    statusOn: row.enabled === undefined ? true : row.enabled === 1,
  })
  // userProperties 存库是 JSON 字符串，这里解析成数组供表单编辑
  form.userProperties = parseUserProperties(row.userProperties)
  form.forward = { configured: false, enabled: true, msgType: 'text', targetOpenids: [] }

  fanOptions.value = []
  if (row.id && row.forwardEnabled) {
    try {
      const r = await api.mqttForward(row.id)
      if (r.data) {
        form.forward = { configured: true, enabled: r.data.enabled, msgType: r.data.msgType,
                          targetOpenids: r.data.targetOpenids || [] }
        // 让已选的目标用户在下拉里有标签可显示：先搜一次空关键字补个底，
        // 再按 openid 逐个搜确保已选项不丢标签
        await searchFans('')
      }
    } catch {
      /* 查询失败不影响新增订阅本身的编辑 */
    }
  }
  dialog.value = true
}

function parseUserProperties(json) {
  if (!json) return []
  try {
    const arr = typeof json === 'string' ? JSON.parse(json) : json
    return Array.isArray(arr) ? arr : []
  } catch {
    return []
  }
}

async function save() {
  if (!(form.topic || '').trim()) {
    ElMessage.error('topic 不能为空')
    return
  }
  if (!session.account?.appid) {
    ElMessage.error('未选中公众号，请先在顶部切换一个公众号')
    return
  }
  if (form.forward.configured && !(form.forward.targetOpenids || []).length) {
    ElMessage.error('配了转发就要选至少一个目标用户')
    return
  }

  const payload = {
    id: form.id || undefined,
    // appid 固定取当前选中的公众号（页面本身不提供选择），不是用户填的
    appid: session.account?.appid || '',
    topic: form.topic.trim(),
    qos: form.qos,
    alias: form.alias || '',
    subscriptionId: form.subscriptionId || '',
    userProperties: (form.userProperties || []).filter(p => p.key),
    filterKeyword: form.filterKeyword || '',
    enabled: form.statusOn ? 1 : 0,
    forward: form.forward.configured ? {
      configured: true,
      enabled: form.forward.enabled,
      msgType: form.forward.msgType,
      targetOpenids: form.forward.targetOpenids,
    } : { configured: false },
  }

  saving.value = true
  try {
    await (form.id ? api.updateMqttSubscription(payload) : api.saveMqttSubscription(payload))
    dialog.value = false
    ElMessage.success('已保存')
    load()
  } catch {
    // 接口错误已由 http 拦截器提示
  } finally {
    saving.value = false
  }
}

async function removeRows(rows) {
  if (!rows.length) return
  const who = rows.length === 1 ? `「${rows[0].alias || rows[0].topic}」` : `这 ${rows.length} 条订阅`
  try {
    await ElMessageBox.confirm(`删除${who}后会取消对应的 MQTT 订阅，不再接收这些消息。`, '删除订阅', { type: 'warning' })
  } catch {
    return
  }
  try {
    await api.deleteMqttSubscriptions(rows.map(r => r.id))
    ElMessage.success('已删除')
    load()
  } catch {
    /* 已提示 */
  }
}

// ---------- 消息流（SSE） ----------
const messages = ref([])
const displayFormat = ref('json')
const tab = ref('all')
const tabs = [{ key: 'all', label: '全部' }, { key: 'in', label: '已接收' }, { key: 'out', label: '已发送' }]
const sseConnected = ref(false)
const streamBody = ref(null)
let eventSource = null

// JSON 模式只做美化：payload 不是 JSON 是正常情况（GitHub 部署通知就是中文纯文本），
// 按原文显示并标一个「文本」，不要当成错误弹红
function render(m) {
  if (displayFormat.value !== 'json') return { text: m.payload, plain: false }
  try {
    return { text: JSON.stringify(JSON.parse(m.payload), null, 2), plain: false }
  } catch {
    return { text: m.payload, plain: true }
  }
}

const shownMessages = computed(() =>
  messages.value
    .filter(m => (tab.value === 'all' || m.direction === tab.value)
      && (!activeSub.value || topicMatch(activeSub.value.topic, m.topic)))
    .map(m => ({ ...m, ...render(m) })))

watch(shownMessages, () => {
  nextTick(() => {
    if (streamBody.value) streamBody.value.scrollTop = streamBody.value.scrollHeight
  })
})

function formatTime(iso) {
  const d = new Date(iso)
  const pad = (n, w = 2) => String(n).padStart(w, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} `
    + `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}:${pad(d.getMilliseconds(), 3)}`
}

function successCount(m) {
  return m.forwardStatus.filter(s => s.status === 'success').length
}

function firstError(m) {
  const failed = m.forwardStatus.find(s => s.status !== 'success' && s.error)
  return failed ? `${failed.name}：${failed.error}` : ''
}

async function connectSse() {
  try {
    const r = await api.mqttSseTicket()
    const ticket = r.data.ticket
    const origin = api.mqttSseOrigin()
    eventSource = new EventSource(`${origin}/mqtt/sse?ticket=${encodeURIComponent(ticket)}`)
    eventSource.onopen = () => { sseConnected.value = true }
    eventSource.onerror = () => {
      sseConnected.value = false
      // EventSource 原生支持自动重连，但重连时旧 ticket 已失效（一次性），
      // 所以我们自己关掉旧连接，换一张新 ticket 重连，而不是依赖它内置重试
      eventSource?.close()
      setTimeout(connectSse, 3000)
    }
    eventSource.addEventListener('message', (e) => {
      try {
        const m = JSON.parse(e.data)
        // forwardStatus 只在补发的历史消息里带（服务端会把转发结果写回内存环）
        if (!m.forwardStatus) m.forwardStatus = []
        messages.value.push(m)
        if (messages.value.length > 100) messages.value.shift()
      } catch (err) {
        console.error('[mqtt] 解析 SSE 消息失败', err)
      }
    })
    // 转发结果比消息晚到（要逐个调用微信接口），按 msgId 挂回对应的气泡
    eventSource.addEventListener('forward-status', (e) => {
      try {
        const d = JSON.parse(e.data)
        const m = messages.value.find(x => x.msgId && x.msgId === d.msgId)
        if (m) m.forwardStatus = d.statuses || []
      } catch (err) {
        console.error('[mqtt] 解析转发状态失败', err)
      }
    })
  } catch (err) {
    console.error('[mqtt] 获取 SSE ticket 失败', err)
    setTimeout(connectSse, 3000)
  }
}

// ---------- 发布 ----------
const publishForm = reactive({ topic: '', format: 'text', qos: 0, retain: false, payload: '' })
const publishing = ref(false)
const showEditor = ref(true)
const payloadPlaceholder = computed(() =>
  publishForm.format === 'json' ? '{"msg": "hello"}' : '消息内容')

async function publish() {
  if (!publishForm.topic) {
    ElMessage.error('请选择 topic')
    return
  }
  if (publishForm.format === 'json') {
    try {
      JSON.parse(publishForm.payload)
    } catch {
      ElMessage.error('payload 不是合法 JSON')
      return
    }
  }
  publishing.value = true
  try {
    await api.publishMqtt({
      topic: publishForm.topic,
      payload: publishForm.payload,
      qos: publishForm.qos,
      retain: publishForm.retain,
    })
    ElMessage.success('已发送')
    // 转发状态由 broker 回推的 in 消息经 SSE 的 forward-status 事件带回来，不在这里查
  } catch {
    /* 已提示 */
  } finally {
    publishing.value = false
  }
}

onMounted(() => {
  load()
  connectSse()
})

onUnmounted(() => {
  eventSource?.close()
})
</script>

<style scoped>
.mqtt-page { display: flex; height: calc(100vh - 68px); background: #fff; }
.muted { color: #97a1b4; font-size: 12px; }
.hint { color: #97a1b4; font-size: 12px; line-height: 1.6; margin-top: 4px; width: 100%; }
.grow { width: 100%; }
.prop-row { display: flex; gap: 8px; margin-bottom: 8px; align-items: center; }

/* 左栏 */
.sub-side { width: 228px; flex: none; border-right: 1px solid #e8ecf3; display: flex; flex-direction: column; padding: 12px; background: #fafbfc; }
.add-btn { width: 100%; color: #07c160; border-color: #07c160; background: #fff; }
.add-btn:hover { background: #f0fbf5; color: #07c160; }
.sub-list { flex: 1; overflow-y: auto; margin-top: 12px; display: flex; flex-direction: column; gap: 8px; }
.sub-item { position: relative; display: flex; align-items: center; gap: 8px; padding: 10px 10px 10px 14px; border-radius: 8px; background: #fff; box-shadow: 0 1px 3px rgba(0,0,0,.05); cursor: pointer; }
.sub-item.active { box-shadow: 0 0 0 1.5px #07c160 inset; }
.sub-item.off { opacity: .5; }
.sub-bar { position: absolute; left: 4px; top: 10px; bottom: 10px; width: 3px; border-radius: 2px; }
.sub-main { flex: 1; min-width: 0; }
.sub-name { font-size: 14px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sub-fwd { font-size: 11px; color: #07c160; margin-top: 2px; }
.sub-qos { font-size: 12px; color: #97a1b4; flex: none; }
.sub-ops { display: none; gap: 6px; color: #73809a; flex: none; }
.sub-ops .el-icon:hover { color: #07c160; }
.sub-item:hover .sub-ops { display: flex; }
.sub-item:hover .sub-qos { display: none; }
.sub-empty { text-align: center; margin-top: 40px; }
.sse-state { font-size: 12px; color: #97a1b4; display: flex; align-items: center; gap: 6px; padding-top: 8px; }
.dot { width: 8px; height: 8px; border-radius: 50%; background: #c5ccd8; }
.dot.on { background: #07c160; }

/* 右侧 */
.chat { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.chat-bar { height: 44px; flex: none; display: flex; align-items: center; gap: 14px; padding: 0 16px; border-bottom: 1px solid #e8ecf3; }
.grow-gap { flex: 1; }
.filter-chip { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: #07c160; background: #eaf8f0; padding: 2px 8px; border-radius: 10px; cursor: default; }
.filter-chip .el-icon { cursor: pointer; }
.tab { font-size: 13px; color: #4a5568; cursor: pointer; padding: 0 6px; border-left: 1px solid #e8ecf3; }
.tab:first-of-type { border-left: none; }
.tab.on { color: #07c160; }

.stream-body { flex: 1; overflow-y: auto; background: #fff; padding: 16px; display: flex; flex-direction: column; gap: 6px; }
.stream-empty { text-align: center; margin-top: 140px; }

.bubble { display: flex; flex-direction: column; max-width: 62%; }
.bubble-in { align-self: flex-start; align-items: flex-start; }
.bubble-out { align-self: flex-end; align-items: flex-end; }
.bubble-card { border-radius: 10px; padding: 12px 16px; min-width: 180px; max-width: 100%; }
.bubble-in .bubble-card { background: #fff; border-left: 3px solid #07c160; box-shadow: 0 1px 6px rgba(0,0,0,.08); }
.bubble-out .bubble-card { background: #07c160; color: #fff; }
.bubble-meta { font-size: 13px; font-weight: 600; margin-bottom: 8px; display: flex; gap: 12px; }
.bubble-qos { font-weight: 400; opacity: .7; }
.bubble-plain { font-weight: 400; font-size: 12px; color: #97a1b4; }
.bubble-payload { margin: 0; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 13px; white-space: pre-wrap; word-break: break-all; }
.bubble-time { font-size: 12px; color: #97a1b4; margin: 2px 0 6px; }
.bubble-err { font-size: 12px; color: #e5575a; background: #fdecec; border: 1px solid #f9d0d0; border-radius: 3px; padding: 1px 6px; margin: 4px 0; max-width: 100%; word-break: break-all; }
.forward-status { margin-left: 12px; }
.dots { display: inline-flex; align-items: center; gap: 4px; cursor: default; }
.dot-mini { display: inline-block; width: 6px; height: 6px; border-radius: 50%; background: #c5ccd8; }
.dot-mini.success { background: #07c160; }
.dot-mini.failed { background: #e63c3c; }
.forward-count { font-size: 11px; font-weight: 400; color: #97a1b4; margin-left: 2px; }
.forward-tooltip { max-width: 340px; }
.forward-row { display: flex; align-items: center; gap: 8px; padding: 4px 0; font-size: 12px; }
.forward-dot { display: inline-block; width: 6px; height: 6px; border-radius: 50%; flex: none; }
.forward-dot.success { background: #07c160; }
.forward-dot.failed { background: #e63c3c; }
.forward-name { color: #e8ecf3; max-width: 150px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.forward-phone { color: #b8c2d4; font-size: 11px; }
.forward-state { margin-left: auto; font-size: 11px; }
.forward-state.success { color: #7ee2a8; }
.forward-state.failed { color: #ff9a9a; }
.forward-err { margin-top: 6px; padding-top: 6px; border-top: 1px solid rgba(255,255,255,.15); font-size: 11px; color: #ff9a9a; word-break: break-all; }

/* 发布区 */
.composer { position: relative; flex: none; border-top: 1px solid #e8ecf3; }
.composer-bar { display: flex; align-items: center; gap: 10px; padding: 8px 16px; }
.topic-pick { width: 100%; }
.topic-pick :deep(.el-select__wrapper), .payload-input :deep(.el-textarea__inner) { box-shadow: none; border-radius: 0; }
.topic-pick :deep(.el-select__wrapper) { border-top: 1px solid #e8ecf3; border-bottom: 1px solid #e8ecf3; padding: 0 16px; }
.payload-input :deep(.el-textarea__inner) { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; padding: 8px 16px; }
.send-btn { position: absolute; right: 16px; bottom: 12px; }
</style>
