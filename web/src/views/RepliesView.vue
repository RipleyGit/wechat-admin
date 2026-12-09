<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h1 class="page-title">自动回复</h1>
        <div class="page-subtitle">配置关键词、关注与事件触发的回复规则</div>
      </div>
      <el-button type="primary" @click="edit({})">新建规则</el-button>
    </div>

    <div class="surface table-surface">
      <el-table :data="list" v-loading="loading">
        <el-table-column prop="ruleName" label="规则名称"/>
        <el-table-column label="触发类型" width="150">
          <template #default="{row}">
            <el-tag :type="TRIGGER_TAG[triggerOf(row)]" size="small">
              {{ TRIGGER_LABEL[triggerOf(row)] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="匹配内容" show-overflow-tooltip>
          <template #default="{row}">
            <span v-if="triggerOf(row) === 'keyword'">{{ row.matchValue }}</span>
            <span v-else class="muted">{{ triggerSummary(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="replyType" label="消息类型" width="100"/>
        <el-table-column prop="replyContent" label="回复内容" show-overflow-tooltip/>
        <el-table-column label="状态" width="100">
          <template #default="{row}">
            <el-tag :type="row.status?'success':'info'">{{ row.status?'启用':'停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140">
          <template #default="{row}">
            <el-button link type="primary" @click="edit(row)">编辑</el-button>
            <el-popconfirm title="确定删除规则？" @confirm="remove(row.ruleId)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination layout="prev,pager,next" :total="total"
                       @current-change="p=>{params.page=p;load()}"/>
      </div>
    </div>

    <el-dialog v-model="dialog" :title="form.ruleId?'编辑规则':'新建规则'" width="620">
      <el-alert v-if="form.trigger!=='keyword'" type="info" :closable="false" show-icon
                class="note"
                title="欢迎语与提醒都会占用一次客服消息额度：微信每轮对话最多 5 条，用完后本轮只能等用户再次发消息。"/>
      <el-form label-width="110">
        <el-form-item label="规则名称">
          <el-input v-model="form.ruleName" maxlength="20" show-word-limit/>
        </el-form-item>

        <el-form-item label="触发类型">
          <el-select v-model="form.trigger">
            <el-option label="关键词 / 事件" value="keyword"/>
            <el-option label="窗口重开欢迎语" value="window_open"/>
            <el-option label="会话收尾提醒" value="window_closing"/>
          </el-select>
        </el-form-item>

        <template v-if="form.trigger==='keyword'">
          <el-form-item v-if="!(form.replyType==='forward'&&form.eventType==='unsubscribe')" label="匹配内容">
            <el-input v-model="form.matchValue" maxlength="200" show-word-limit
                      placeholder="如 subscribe、关键词或菜单 KEY"/>
          </el-form-item>
          <el-form-item v-if="form.replyType!=='forward'" label="匹配模式">
            <el-switch v-model="form.exactMatch" active-text="精确匹配"/>
          </el-form-item>
          <el-form-item v-if="form.replyType==='forward'&&form.eventType!=='unsubscribe'" label="匹配模式">
            <el-select v-model="form.matchMode">
              <el-option label="精确" value="exact"/>
              <el-option label="包含" value="contains"/>
              <el-option label="右模糊（前缀）" value="prefix"/>
            </el-select>
          </el-form-item>
          <el-form-item v-if="form.replyType==='forward'" label="事件类型">
            <el-select v-model="form.eventType" clearable placeholder="不限">
              <el-option label="扫码 SCAN" value="SCAN"/>
              <el-option label="关注 subscribe" value="subscribe"/>
              <el-option label="取消关注 unsubscribe" value="unsubscribe"/>
            </el-select>
          </el-form-item>
        </template>

        <el-form-item v-if="form.trigger==='window_open'" label="触发时机">
          <span class="muted">粉丝发来消息，且距上次互动已超过 48 小时（微信窗口重开）时发送一次</span>
        </el-form-item>

        <template v-if="form.trigger==='window_closing'">
          <el-form-item label="提醒阈值">
            <el-input-number v-model="form.thresholdCount" :min="1" :max="5" :step="1"/>
            <span class="muted unit">本轮已发满 {{ form.thresholdCount - 1 }} 条时提醒</span>
          </el-form-item>
          <el-form-item label="提前提醒">
            <el-input-number v-model="form.remindBeforeHours" :min="1" :max="47" :step="1"/>
            <span class="muted unit">窗口剩余不足该小时数时提醒</span>
          </el-form-item>
          <el-form-item label="复查间隔">
            <el-input-number v-model="form.recheckMinutes" :min="1" :max="1440" :step="1"/>
            <span class="muted unit">分钟检查一次，两个条件任一满足即发送</span>
          </el-form-item>
          <el-form-item label="触发时机">
            <span class="muted">粉丝每发一条消息重置一轮，本轮只提醒一次</span>
          </el-form-item>
        </template>

        <el-form-item label="消息类型">
          <el-select v-model="form.replyType">
            <el-option label="文本" value="text"/>
            <el-option label="图片" value="image"/>
            <el-option label="语音" value="voice"/>
            <el-option label="视频" value="video"/>
            <el-option label="图文" value="news"/>
            <el-option v-if="form.trigger==='keyword'" label="转发" value="forward"/>
          </el-select>
        </el-form-item>

        <el-form-item label="回复内容">
          <el-input v-model="form.replyContent" type="textarea" :rows="5" maxlength="1024"
                    show-word-limit placeholder="文本内容或素材 mediaId / 图文 JSON"/>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.status"/>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog=false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import {onMounted, reactive, ref} from 'vue';
import {ElMessage} from 'element-plus';
import {api} from '@/api/console';

const TRIGGER_LABEL = {keyword: '关键词/事件', window_open: '重开欢迎语', window_closing: '收尾提醒'};
const TRIGGER_TAG = {keyword: 'info', window_open: 'success', window_closing: 'warning'};

const list = ref([]);
const total = ref(0);
const loading = ref(false);
const dialog = ref(false);
const params = reactive({page: 1, limit: 10});
const form = reactive({});

function triggerOf(row) {
  return row.triggerType || 'keyword';
}

function triggerSummary(row) {
  if (row.triggerType === 'window_open') return '窗口重开时发送';
  if (row.triggerType === 'window_closing') {
    return `已发满 ${row.thresholdCount - 1} 条或剩余 ${row.remindBeforeHours} 小时`;
  }
  return '';
}

async function load() {
  loading.value = true;
  try {
    const r = await api.rules(params);
    list.value = r.data.list;
    total.value = r.data.totalCount;
  } finally {
    loading.value = false;
  }
}

function edit(row) {
  Object.assign(form, {
    ruleId: null, ruleName: '', trigger: 'keyword', matchValue: '', exactMatch: false,
    matchMode: 'exact', eventType: null, replyType: 'text', replyContent: '', status: true,
    thresholdCount: 4, remindBeforeHours: 6, recheckMinutes: 10
  }, row);
  // 后端列名是 trigger_type，实体字段是 triggerType
  form.trigger = row.triggerType || 'keyword';
  dialog.value = true;
}

async function save() {
  const payload = {...form, triggerType: form.trigger};
  delete payload.trigger;
  if (payload.triggerType !== 'keyword') {
    // 这两类规则不参与关键词匹配，置空避免列表里显示成关键词规则
    payload.matchValue = '';
    payload.eventType = null;
    payload.replyType = payload.replyType === 'forward' ? 'text' : payload.replyType;
  }
  if (payload.ruleId) await api.updateRule(payload);
  else await api.saveRule(payload);
  dialog.value = false;
  ElMessage.success('已保存');
  load();
}

async function remove(id) {
  await api.deleteRules([id]);
  ElMessage.success('已删除');
  load();
}

onMounted(load);
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.muted { color: var(--el-text-color-secondary); font-size: 13px; }
.unit { margin-left: 8px; }
.note { margin-bottom: 16px; }
</style>
