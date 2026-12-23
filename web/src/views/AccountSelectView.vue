<template>
  <div class="accounts">
    <header>
      <div>
        <h1>选择工作公众号</h1>
        <p>选择后即可进入对应账号的运营工作台</p>
      </div>
      <div class="header-actions">
        <el-button :icon="Plus" type="primary" @click="openCreate">接入公众号</el-button>
        <el-button text @click="logout">退出登录</el-button>
      </div>
    </header>

    <div v-loading="loading" class="account-grid">
      <article v-for="item in list" :key="item.accountId" :class="{ active: selected?.accountId === item.accountId }" class="account-card">
        <button class="account-select" @click="selected = item">
          <span class="avatar">{{ item.name.slice(0, 1) }}</span>
          <span class="account-copy">
            <b>{{ item.name }}</b>
            <small>{{ item.appid }}</small>
          </span>
          <el-icon v-if="selected?.accountId === item.accountId"><CircleCheckFilled /></el-icon>
        </button>
        <div class="account-meta">
          <el-tag :type="item.secretConfigured && item.tokenConfigured ? 'success' : 'warning'" size="small">
            {{ item.secretConfigured && item.tokenConfigured ? '已配置' : '待完善' }}
          </el-tag>
          <el-button :icon="EditPen" text @click="openEdit(item)">配置</el-button>
        </div>
      </article>
    </div>

    <el-empty v-if="!loading && !list.length" description="尚未接入公众号">
      <el-button :icon="Plus" type="primary" @click="openCreate">接入公众号</el-button>
    </el-empty>

    <footer>
      <el-button type="primary" :disabled="!selected" @click="confirm">进入工作台</el-button>
    </footer>
  </div>

  <el-drawer v-model="drawerOpen" :title="editing ? '编辑公众号配置' : '接入公众号'" direction="rtl" size="560px" destroy-on-close>
    <el-form :model="form" label-position="top" @submit.prevent>
      <el-alert type="info" :closable="false" show-icon>
        <template #title>AppSecret、Token 和 AES Key 仅在保存时提交，不会在页面再次显示。</template>
      </el-alert>

      <div class="form-grid">
        <el-form-item label="公众号名称" required>
          <el-input v-model.trim="form.name" placeholder="例如：美利善服务号" maxlength="50" />
        </el-form-item>
        <el-form-item label="账号类型" required>
          <el-select v-model="form.type">
            <el-option label="服务号" :value="1" />
            <el-option label="订阅号" :value="2" />
          </el-select>
        </el-form-item>
      </div>

      <el-form-item label="AppID" required>
        <el-input v-model.trim="form.appid" :disabled="editing" placeholder="wx 开头的公众号 AppID" maxlength="20" />
      </el-form-item>

      <el-form-item label="AppSecret" required>
        <el-input v-model="form.secret" type="password" show-password :placeholder="editing ? '留空则保持现有 AppSecret 不变' : '从微信开发者平台复制'" />
      </el-form-item>

      <el-form-item label="消息推送 Token" required>
        <el-input v-model.trim="form.token" :placeholder="editing ? '留空则保持现有 Token 不变' : '3 至 32 位自定义字符串'" />
      </el-form-item>

      <el-form-item label="消息加密方式">
        <el-radio-group v-model="encryptionMode">
          <el-radio-button label="plain">明文模式</el-radio-button>
          <el-radio-button label="aes">安全模式</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item v-if="encryptionMode === 'aes'" label="EncodingAESKey" :required="!editing">
        <el-input v-model.trim="form.aesKey" type="password" show-password :placeholder="editing ? '留空则保持现有 AES Key 不变' : '微信开发者平台提供的 43 位密钥'" maxlength="43" />
      </el-form-item>

      <el-form-item label="认证状态">
        <el-switch v-model="form.verified" active-text="已认证" inactive-text="未认证" />
      </el-form-item>

      <!--
        门户小程序：原先是 WX_MINI_APPID / WX_MINI_SECRET 两个环境变量，改成挂在公众号上。
        不填就是这个公众号没有配套小程序，不影响公众号本身的任何功能
      -->
      <el-divider content-position="left">门户小程序（选填）</el-divider>

      <el-form-item label="小程序 AppID">
        <el-input v-model.trim="form.miniAppid" maxlength="64"
                  :placeholder="editing ? '留空则保持现有关联不变，解除请点下方按钮' : 'wx 开头的小程序 AppID，不填表示本公众号无配套小程序'" />
        <div class="hint">
          小程序登录时按它反查本公众号，拿到下面的 AppSecret，并据此决定小程序用户关联到哪个公众号的粉丝。
          一个小程序只能挂在一个公众号下。
        </div>
      </el-form-item>

      <el-form-item label="小程序 AppSecret">
        <el-input v-model="form.miniSecret" type="password" show-password
                  :placeholder="miniSecretConfigured ? '留空则保持现有 AppSecret 不变' : '微信公众平台 → 开发管理 → 开发设置 → 开发者ID'" />
        <div class="hint">
          <template v-if="miniSecretConfigured">已配置。</template>
          <template v-else>
            <b>尚未配置</b>，<code>code</code> 登录会直接报错。
          </template>
          小程序后台只显示一次，重置会让旧值立即失效。
        </div>
      </el-form-item>

      <el-form-item v-if="editing && (form.miniAppid || miniSecretConfigured)">
        <el-button text type="danger" @click="clearMini">解除小程序关联</el-button>
        <span class="hint" style="margin-left: 8px">清空 AppID 和 AppSecret，该小程序的登录接口将不可用</span>
      </el-form-item>

      <el-divider content-position="left">扫码绑定回调（选填）</el-divider>

      <el-form-item label="回调域名白名单">
        <el-input v-model="form.scanCallbackHosts" type="textarea" :rows="2"
                  placeholder="只填主机名，多个用逗号或换行分隔，如 pco.bleem.site" />
        <div class="hint">
          业务系统用推送密钥生成「扫码绑定」二维码时传的 callbackUrl 必须是 https，且主机名精确命中这里的某一项。
          留空表示不允许任何回调。
        </div>
      </el-form-item>

      <section class="callback">
        <div>
          <span>消息推送 URL</span>
          <code>{{ callbackUrl }}</code>
        </div>
        <el-button :icon="DocumentCopy" circle title="复制回调地址" @click="copyCallback" />
      </section>

      <!-- 推送密钥由本系统生成，和微信那边的配置无关，所以不跟着「保存配置」走，点按钮就立即生效 -->
      <el-form-item v-if="editing" label="推送密钥" class="notify-secret">
        <div class="secret-row">
          <el-input :model-value="notifySecret" readonly type="password" show-password
                    placeholder="尚未生成" class="mono" />
          <el-button :icon="DocumentCopy" :disabled="!notifySecret" title="复制推送密钥" @click="copySecret" />
          <el-button :icon="Refresh" :loading="regenerating" @click="regenerateSecret">
            {{ notifySecret ? '刷新' : '生成' }}
          </el-button>
        </div>
        <div class="hint">
          外部系统调用消息推送网关时放在请求头 <code>X-Notify-Secret</code> 里，系统据此确定是哪个公众号。
          这个公众号下允许接口调用的通道都能用它触发。
        </div>
      </el-form-item>
      <div v-else class="hint">保存后可在编辑配置里生成推送密钥</div>
    </el-form>

    <template #footer>
      <div class="drawer-actions">
        <el-button @click="drawerOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { CircleCheckFilled, DocumentCopy, EditPen, Plus, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '@/api/console'
import { session } from '@/lib/session'
import router from '@/router'

const list = ref([])
const selected = ref(null)
const loading = ref(true)
const drawerOpen = ref(false)
const editing = ref(false)
const saving = ref(false)
const encryptionMode = ref('aes')
const form = reactive(emptyForm())
const notifySecret = ref('')
const regenerating = ref(false)
/** 小程序 AppSecret 后端只回「配过没有」，不回明文，所以单独记一个状态给占位符和提示用 */
const miniSecretConfigured = ref(false)
/** 点过「解除小程序关联」。只是个意图标记，真正生效要点保存 */
const miniCleared = ref(false)

const callbackUrl = computed(() => {
  const appid = form.appid || '你的AppID'
  return `${window.location.origin}/wx/wx/msg/${appid}`
})

function emptyForm() {
  return {
    accountId: '',
    appid: '',
    name: '',
    type: 1,
    verified: true,
    secret: '',
    token: '',
    aesKey: '',
    miniAppid: '',
    miniSecret: '',
    scanCallbackHosts: '',
  }
}

async function load() {
  loading.value = true
  try {
    list.value = (await api.accounts()).data || []
    selected.value = list.value.find((item) => item.accountId === selected.value?.accountId) || list.value[0] || null
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = false
  encryptionMode.value = 'aes'
  Object.assign(form, emptyForm())
  notifySecret.value = ''
  miniSecretConfigured.value = false
  miniCleared.value = false
  drawerOpen.value = true
}

async function openEdit(item) {
  const [accountRes, secretRes] = await Promise.all([
    api.accountConfig(item.accountId),
    api.notifySecret(item.accountId),
  ])
  const account = accountRes.data
  notifySecret.value = secretRes.data?.notifySecret || ''
  editing.value = true
  encryptionMode.value = account.aesKeyConfigured ? 'aes' : 'plain'
  miniSecretConfigured.value = !!account.miniSecretConfigured
  miniCleared.value = false
  Object.assign(form, {
    accountId: account.accountId,
    appid: account.appid,
    name: account.name,
    type: account.type,
    verified: account.verified,
    secret: '',
    token: '',
    aesKey: '',
    // appid 不是密钥，回显出来方便改；AppSecret 永远留空，留空即「保持不变」
    miniAppid: account.miniAppid || '',
    miniSecret: '',
    // 后端存逗号分隔，编辑时一行一个更好读
    scanCallbackHosts: (account.scanCallbackHosts || '').split(',').filter(Boolean).join('\n'),
  })
  drawerOpen.value = true
}

/**
 * 解除小程序关联
 *
 * 只清输入框 + 记一个意图标记，真正生效要点「保存配置」。清空和「留空表示不改」
 * 在同一个输入框里无法区分，所以后端靠 clearMini 这个显式开关识别，
 * 和 EncodingAESKey 的 clearAesKey 是同一套路。
 */
async function clearMini() {
  try {
    await ElMessageBox.confirm(
      '解除后这个小程序的登录接口会报「未配置 AppSecret」，门户登录不可用，直到重新填回来。',
      '解除小程序关联',
      { type: 'warning', confirmButtonText: '解除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  form.miniAppid = ''
  form.miniSecret = ''
  miniSecretConfigured.value = false
  miniCleared.value = true
  ElMessage.info('点「保存配置」后生效')
}

async function copyCallback() {
  try {
    await navigator.clipboard.writeText(callbackUrl.value)
    ElMessage.success('回调地址已复制')
  } catch {
    ElMessage.warning('复制失败，请手动复制回调地址')
  }
}

async function copySecret() {
  try {
    await navigator.clipboard.writeText(notifySecret.value)
    ElMessage.success('推送密钥已复制')
  } catch {
    ElMessage.warning('复制失败，请点眼睛图标显示后手动复制')
  }
}

async function regenerateSecret() {
  if (notifySecret.value) {
    try {
      await ElMessageBox.confirm(
        '刷新后旧密钥立即失效，正在用它调用网关的外部系统（例如 GitHub 部署通知）会推送失败，直到换上新密钥。',
        '刷新推送密钥',
        { type: 'warning', confirmButtonText: '刷新', cancelButtonText: '取消' },
      )
    } catch {
      return
    }
  }
  regenerating.value = true
  try {
    notifySecret.value = (await api.regenerateNotifySecret(form.accountId)).data?.notifySecret
    ElMessage.success('推送密钥已生成，记得同步到调用方')
  } finally {
    regenerating.value = false
  }
}

async function save() {
  if (!form.name || !form.appid || (!editing.value && (!form.secret || !form.token))) {
    ElMessage.warning('请填写公众号名称、AppID、AppSecret 和 Token')
    return
  }
  if (encryptionMode.value === 'aes' && !editing.value && form.aesKey.length !== 43) {
    ElMessage.warning('安全模式需要填写 43 位 EncodingAESKey')
    return
  }
  // 登录接口是按 mini_appid 反查 AppSecret 的，只填 secret 不填 appid 永远用不上
  if (form.miniSecret && !form.miniAppid) {
    ElMessage.warning('填了小程序 AppSecret 就必须填小程序 AppID')
    return
  }

  saving.value = true
  try {
    const { data: account } = await api.saveAccountConfig({
      ...form,
      clearAesKey: encryptionMode.value === 'plain',
      // 点过解除、并且之后没再填回内容，才真的让后端清空
      clearMini: miniCleared.value && !form.miniAppid && !form.miniSecret,
    })
    await load()
    selected.value = list.value.find((item) => item.accountId === account.accountId) || selected.value
    drawerOpen.value = false
    ElMessage.success('公众号配置已保存，请到微信开发者平台提交消息推送配置')
  } finally {
    saving.value = false
  }
}

async function confirm() {
  session.account = selected.value
  await api.context()
  router.replace('/')
}

function logout() {
  session.clear()
  router.replace('/login')
}

onMounted(load)
</script>

<style scoped>
.accounts { max-width: 1050px; margin: 0 auto; padding: 72px 28px; }
.accounts header, .header-actions, footer, .drawer-actions { display: flex; align-items: center; }
.accounts header { justify-content: space-between; }
.header-actions { gap: 8px; }
.accounts h1 { margin: 0; font-size: 30px; }
.accounts p { color: #73809a; }
.account-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; margin-top: 36px; }
.account-card { background: #fff; border: 1px solid #e6ebf2; border-radius: 8px; overflow: hidden; }
.account-card.active { border-color: #16a36a; box-shadow: 0 0 0 2px #d9f3e8; }
.account-select { width: 100%; display: flex; align-items: center; gap: 14px; text-align: left; background: transparent; border: 0; padding: 20px; cursor: pointer; }
.avatar { display: grid; place-items: center; width: 44px; height: 44px; border-radius: 50%; background: #dff5eb; color: #16875a; font-weight: 700; }
.account-copy { min-width: 0; flex: 1; }
.account-copy b, .account-copy small { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.account-copy small { margin-top: 6px; color: #8793a9; }
.account-select .el-icon { color: #16a36a; }
.account-meta { display: flex; align-items: center; justify-content: space-between; min-height: 42px; padding: 0 12px; border-top: 1px solid #edf0f5; }
footer { justify-content: flex-end; margin-top: 24px; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.callback { display: flex; align-items: center; gap: 12px; padding: 14px; border: 1px solid #dfe7e3; background: #f7fbf8; border-radius: 6px; }
.callback > div { min-width: 0; flex: 1; }
.callback span, .callback code { display: block; }
.callback span { margin-bottom: 6px; color: #66748d; font-size: 12px; }
.callback code { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #195e40; font-size: 12px; }
.drawer-actions { justify-content: flex-end; gap: 10px; }
.notify-secret { margin-top: 18px; }
.secret-row { display: flex; gap: 8px; width: 100%; }
.secret-row .el-input { flex: 1; }
.mono :deep(input) { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }
.hint { margin-top: 6px; color: #8793a9; font-size: 12px; line-height: 1.6; }
.hint code { color: #195e40; }
</style>
