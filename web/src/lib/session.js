const TOKEN_KEY = 'wechat-console-token'
const ACCOUNT_KEY = 'wechat-console-account'

export const session = {
  get token() {
    return sessionStorage.getItem(TOKEN_KEY) || ''
  },
  set token(value) {
    value ? sessionStorage.setItem(TOKEN_KEY, value) : sessionStorage.removeItem(TOKEN_KEY)
  },
  get account() {
    const raw = sessionStorage.getItem(ACCOUNT_KEY)
    return raw ? JSON.parse(raw) : null
  },
  set account(value) {
    if (value) {
      sessionStorage.setItem(ACCOUNT_KEY, JSON.stringify(value))
      // 后端只认 accountId cookie（CurrentAccountResolver），appid 不再进浏览器。
      // 顺手清掉旧 appid cookie：上线前打开的页面可能还留着它
      document.cookie = `accountId=${encodeURIComponent(value.accountId)}; Path=/; SameSite=Lax`
      document.cookie = 'appid=; Path=/; Max-Age=0; SameSite=Lax'
    } else {
      sessionStorage.removeItem(ACCOUNT_KEY)
      document.cookie = 'accountId=; Path=/; Max-Age=0; SameSite=Lax'
      document.cookie = 'appid=; Path=/; Max-Age=0; SameSite=Lax'
    }
  },
  clear() {
    this.token = ''
    this.account = null
  },
}
