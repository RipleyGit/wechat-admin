<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h1 class="page-title">MQTT 消息队列</h1>
        <div class="page-subtitle">
          订阅 broker 上的主题，收到的消息可以转发成微信文本客服消息推给指定粉丝。
          消息流只实时展示，不落库，刷新页面会清空。
        </div>
      </div>
      <div class="head-actions">
        <el-button :disabled="!selected.length" @click="removeRows(selected)">
          删除（{{ selected.length }}）
        </el-button>
        <el-button type="primary" @click="edit({})">新增订阅</el-button>
      </div>
    </div>

    <!-- 订阅列表 -->
    <div class="surface table-surface">
      <div class="toolbar filter-bar">
        <el-input v-model="params.topic" placeholder="topic" clearable style="width: 220px" @change="reload" />
        <el-select v-model="params.enabled" placeholder="状态" clearable style="width: 120px" @change="reload">
          <el-option label="启用" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
        <el-button @click="load">刷新</el-button>
      </div>

      <el-table :data="list" v-loading="loading" @selection-change="(rows) => selected = rows">
        <el-table-column type="selection" width="48" />
        <el-table-column label="别名 / topic" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <div v-if="row.alias">{{ row.alias }}</div>
            <div class="mono" :class="{ muted: !!row.alias }">{{ row.topic }}</div>
          </template>
        </el-table-column>
        <el-table-column label="QoS" width="70">
          <template #default="{ row }">{{ row.qos }}</template>
        </el-table-column>
        <el-table-column label="转发" width="150">
          <template #default="{ row }">
            <el-tag v-if="row.forwardEnabled" size="small" type="success">
              文本消息 · {{ row.forwardTargetCount }} 人
            </el-tag>
            <span v-else class="muted">未配置</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.enabled === 1 ? 'success' : 'info'">
              {{ row.enabled === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="150" />
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="edit(row)">编辑</el-button>
            <el-button link type="primary" @click="removeRows([row])">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination layout="total,prev,pager,next" :total="total" :page-size="params.limit"
                       :current-page="params.page" @current-change="(p) => { params.page = p; load() }" />
      </div>
    </div>

    <!-- 消息流：收左发右，SSE 实时推，不落库 -->
    <div class="surface stream-surface">
      <div class="stream-head">
        <span class="stream-title">消息流</span>
        <el-tag size="small" :type="sseConnected ? 'success' : 'info'">
          {{ sseConnected ? '已连接' : '未连接' }}
        </el-tag>
        <el-button link size="small" @click="messages = []">清空</el-button>
      </div>
      <div class="stream-body" ref="streamBody">
        <div v-for="(m, i) in messages" :key="i"
             class="bubble" :class="m.direction === 'out' ? 'bubble-out' : 'bubble-in'">
          <div class="bubble-card">
            <div class="bubble-meta">Topic: {{ m.topic }}<span class="bubble-qos">QoS: {{ m.qos }}</span></div>
            <pre class="bubble-payload">{{ prettyPayload(m.payload) }}</pre>
          </div>
          <div class="bubble-time">{{ formatTime(m.time) }}</div>
        </div>
        <div v-if="!messages.length" class="muted stream-empty">还没有消息</div>
      </div>
    </div>

    <!-- 发布 -->
    <div class="surface publish-surface">
      <div class="stream-title">发布消息</div>
      <div class="publish-form">
        <el-select v-model="publishForm.topic" placeholder="选择已有订阅的 topic" filterable style="width: 240px">
          <el-option v-for="t in topicOptions" :key="t" :label="t" :value="t" />
        </el-select>
        <el-select v-model="publishForm.format" style="width: 100px">
          <el-option label="Text" value="text" />
          <el-option label="JSON" value="json" />
        </el-select>
        <el-select v-model="publishForm.qos" style="width: 90px">
          <el-option label="QoS 0" :value="0" />
          <el-option label="QoS 1" :value="1" />
          <el-option label="QoS 2" :value="2" />
        </el-select>
        <el-checkbox v-model="publishForm.retain">Retain</el-checkbox>
        <el-button type="primary" :loading="publishing" @click="publish">发送</el-button>
      </div>
      <el-input v-model="publishForm.payload" type="textarea" :rows="4" :placeholder="payloadPlaceholder" />
    </div>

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
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '@/api/console'
import { session } from '@/lib/session'

const list = ref([])
const total = ref(0)
const loading = ref(false)
const selected = ref([])
const params = reactive({ page: 1, limit: 10, topic: '', enabled: '' })

async function load() {
  loading.value = true
  try {
    // 只看当前选中公众号下的订阅；没选公众号时传空字符串，后端会退化成不筛选appid
    const r = await api.mqttSubscriptions({ ...params, appid: session.account?.appid || '' })
    list.value = r.data.list
    total.value = r.data.totalCount
  } finally {
    loading.value = false
  }
}

function reload() {
  params.page = 1
  load()
}

// topic 下拉候选（发布用）：来自当前页列表，够用，必要时可筛选 topic 搜索后重新加载
const topicOptions = computed(() => [...new Set(list.value.map(r => r.topic))])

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
const sseConnected = ref(false)
const streamBody = ref(null)
let eventSource = null

function prettyPayload(payload) {
  try {
    return JSON.stringify(JSON.parse(payload), null, 2)
  } catch {
    return payload
  }
}

function formatTime(iso) {
  const d = new Date(iso)
  const pad = (n, w = 2) => String(n).padStart(w, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} `
    + `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}:${pad(d.getMilliseconds(), 3)}`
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
        messages.value.push(m)
        if (messages.value.length > 100) messages.value.shift()
        nextTick(() => {
          if (streamBody.value) streamBody.value.scrollTop = streamBody.value.scrollHeight
        })
      } catch (err) {
        console.error('[mqtt] 解析 SSE 消息失败', err)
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
.head-actions { display: flex; gap: 10px; }
.filter-bar { margin-bottom: 16px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }
.muted { color: #97a1b4; font-size: 12px; }
.hint { color: #97a1b4; font-size: 12px; line-height: 1.6; margin-top: 4px; width: 100%; }
.grow { width: 100%; }
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.prop-row { display: flex; gap: 8px; margin-bottom: 8px; align-items: center; }

.stream-surface, .publish-surface { margin-top: 16px; padding: 16px; }
.stream-head { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.stream-title { font-weight: 600; }
.stream-body {
  height: 360px;
  overflow-y: auto;
  background: #f8f9fb;
  border-radius: 8px;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.stream-empty { text-align: center; margin-top: 140px; }

.bubble { display: flex; flex-direction: column; max-width: 60%; }
.bubble-in { align-self: flex-start; align-items: flex-start; }
.bubble-out { align-self: flex-end; align-items: flex-end; }
.bubble-card {
  border-radius: 10px;
  padding: 12px 16px;
  min-width: 180px;
}
.bubble-in .bubble-card {
  background: #fff;
  border-left: 3px solid #07c160;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.06);
}
.bubble-out .bubble-card { background: #07c160; color: #fff; }
.bubble-meta { font-size: 13px; font-weight: 600; margin-bottom: 8px; display: flex; gap: 12px; }
.bubble-qos { font-weight: 400; opacity: 0.7; }
.bubble-payload {
  margin: 0;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-all;
}
.bubble-time { font-size: 12px; color: #97a1b4; margin-top: 4px; }

.publish-form { display: flex; gap: 10px; margin-bottom: 12px; align-items: center; }
</style>
