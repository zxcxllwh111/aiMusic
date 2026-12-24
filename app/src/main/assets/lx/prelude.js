/*
 * LX Music 自定义音源运行时（由 LxJsRuntime 注入）
 * 只实现 musicUrl 解析所需的最小 API：
 *   globalThis.lx: EVENT_NAMES / on / send / request / utils / env / version / currentScriptInfo
 * 说明：
 *   - lx.request 通过 __bridge 同步阻塞调用原生（OkHttp），回调同步触发，
 *     因此脚本里的 Promise 链会在一次 evaluate 内跑完（依赖 QuickJS 的微任务队列）。
 *   - 事件注册表与结果都挂在 globalThis 上，原生侧通过 evaluate 读取。
 */
;(function () {
  var state = { handler: null, result: null, error: null }
  globalThis.__lxState = state
  globalThis.__lxInited = null
  globalThis.__lxDiag = { sends: [] }

  // 脚本里的异常/未处理 rejection 默认是「静默」的：Kotlin 侧 evaluateJavascript
  // 拿不到，于是上层只能报笼统的「未发送 inited」。这里记下来供原生读取。
  globalThis.__lxLastError = null

  function recordError(msg) {
    var text = String(msg == null || msg === '' ? 'unknown error' : msg)
    try { globalThis.__lxLastError = text } catch (e) {}
    try { __bridge.log('error', text) } catch (e) {}
  }

  window.addEventListener('error', function (e) {
    recordError(e && (e.message || (e.error && e.error.message) || e.error))
  })
  window.addEventListener('unhandledrejection', function (e) {
    var reason = e && e.reason
    recordError(reason && (reason.message || reason))
  })

  function toStr(args) {
    var out = []
    for (var i = 0; i < args.length; i++) {
      var v = args[i]
      if (v instanceof Error) out.push(String(v.message || v))
      else if (v !== null && typeof v === 'object') {
        try { out.push(JSON.stringify(v)) } catch (e) { out.push(String(v)) }
      } else out.push(String(v))
    }
    return out.join(' ')
  }

  function logAt(level) {
    return function () {
      try { __bridge.log(level, toStr(arguments)) } catch (e) {}
    }
  }

  globalThis.console = {
    log: logAt('log'),
    info: logAt('info'),
    warn: logAt('warn'),
    error: logAt('error'),
    debug: logAt('debug'),
    group: function () {},
    groupEnd: function () {},
    table: function () {},
    trace: function () {}
  }

  var EVENT_NAMES = { inited: 'inited', request: 'request', updateAlert: 'updateAlert' }

  globalThis.lx = {
    version: '2.0.0',
    env: 'mobile',
    currentScriptInfo: { name: '', description: '', version: '', author: '', homepage: '' },
    EVENT_NAMES: EVENT_NAMES,
    on: function (name, handler) {
      if (name === EVENT_NAMES.request && typeof handler === 'function') state.handler = handler
    },
    send: function (name, data) {
      try { globalThis.__lxDiag.sends.push(String(name)) } catch (e) {}
      if (name === EVENT_NAMES.inited) {
        try { globalThis.__lxInited = JSON.stringify(data) } catch (e) { globalThis.__lxInited = null }
      } else if (name === EVENT_NAMES.updateAlert) {
        try { __bridge.log('update', JSON.stringify(data)) } catch (e) {}
      }
    },
    request: function (url, options, callback) {
      var resp
      try {
        resp = JSON.parse(__bridge.request(String(url), JSON.stringify(options || {})))
      } catch (e) {
        if (typeof callback === 'function') callback(new Error('bridge error: ' + ((e && e.message) || e)), null)
        return function () {}
      }
      if (!resp || resp.ok !== true) {
        if (typeof callback === 'function') callback(new Error((resp && resp.error) || 'request failed'), null)
        return function () {}
      }
      var body = resp.body
      if (typeof body === 'string') {
        var t = body.replace(/^\s+/, '')
        if (t.charAt(0) === '{' || t.charAt(0) === '[') {
          try { body = JSON.parse(body) } catch (e) {}
        }
      }
      if (typeof callback === 'function') {
        callback(null, { statusCode: resp.status, headers: resp.headers || {}, body: body })
      }
      return function () {}
    },
    utils: {
      buffer: {
        from: function (input, enc) { return __lxBufferFrom(input, enc) },
        bufToString: function (buf, enc) { return __lxBufferToString(buf, enc) }
      },
      crypto: {
        md5: function (str) { return __bridge.md5(String(str)) },
        randomBytes: function (size) { return __bridge.randomBytes(String(Number(size) || 0)) },
        aesEncrypt: function (buf, mode, key, iv) {
          return __lxFromB64(__bridge.aesEncrypt(__lxToB64(buf), String(mode), String(key), String(iv)))
        },
        rsaEncrypt: function (buf, key) {
          return __lxFromB64(__bridge.rsaEncrypt(__lxToB64(buf), String(key)))
        }
      },
      zlib: {
        inflate: function (buf) { return Promise.resolve(__lxFromB64(__bridge.zlibInflate(__lxToB64(buf)))) },
        deflate: function (buf) { return Promise.resolve(__lxFromB64(__bridge.zlibDeflate(__lxToB64(buf)))) }
      }
    }
  }

  // 调用脚本注册的 request handler；结果/错误写回 globalThis 供原生读取
  globalThis.__lxInvoke = function (payloadJson) {
    if (typeof state.handler !== 'function') {
      globalThis.__lxError = 'source has no request handler'
      return 'error'
    }
    globalThis.__lxResult = null
    globalThis.__lxError = null
    var p
    try {
      p = state.handler(JSON.parse(payloadJson))
    } catch (e) {
      globalThis.__lxError = String((e && e.message) || e)
      return 'error'
    }
    Promise.resolve(p).then(
      function (v) {
        if (v === undefined || v === null) {
          globalThis.__lxError = '音源没有返回可下载地址（可能无版权或不支持该曲目）'
          return
        }
        if (typeof v === 'string') globalThis.__lxResult = v
        else { try { globalThis.__lxResult = JSON.stringify(v) } catch (e) { globalThis.__lxResult = null } }
      },
      function (e) { globalThis.__lxError = String((e && e.message) || e) }
    )
    return 'async'
  }

  // ---- Buffer 小工具（脚本里 crypto/zlib 需要字节数组）----
  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

  function bytesToB64(bytes) {
    var out = ''
    for (var i = 0; i < bytes.length; i += 3) {
      var b0 = bytes[i], b1 = bytes[i + 1], b2 = bytes[i + 2]
      out += B64.charAt(b0 >> 2)
      out += B64.charAt(((b0 & 3) << 4) | ((b1 === undefined ? 0 : b1) >> 4))
      out += b1 === undefined ? '=' : B64.charAt(((b1 & 15) << 2) | ((b2 === undefined ? 0 : b2) >> 6))
      out += b2 === undefined ? '=' : B64.charAt(b2 & 63)
    }
    return out
  }

  function b64ToBytes(str) {
    var clean = String(str).replace(/[^A-Za-z0-9+/=]/g, '')
    var out = []
    for (var i = 0; i < clean.length; i += 4) {
      var c0 = B64.indexOf(clean.charAt(i))
      var c1 = B64.indexOf(clean.charAt(i + 1))
      var c2 = B64.indexOf(clean.charAt(i + 2))
      var c3 = B64.indexOf(clean.charAt(i + 3))
      out.push(((c0 << 2) | (c1 >> 4)) & 255)
      if (c2 >= 0) out.push(((c1 & 15) << 4) | (c2 >> 2))
      if (c3 >= 0) out.push(((c2 & 3) << 6) | c3)
    }
    return out
  }

  function utf8ToBytes(str) {
    var out = []
    for (var i = 0; i < str.length; i++) {
      var c = str.charCodeAt(i)
      if (c < 128) out.push(c)
      else if (c < 2048) { out.push((c >> 6) | 192, (c & 63) | 128) }
      else { out.push((c >> 12) | 224, ((c >> 6) & 63) | 128, (c & 63) | 128) }
    }
    return out
  }

  function bytesToUtf8(bytes) {
    var out = ''
    for (var i = 0; i < bytes.length; i++) {
      var b = bytes[i]
      if (b < 128) out += String.fromCharCode(b)
      else if (b > 191 && b < 224) { out += String.fromCharCode(((b & 31) << 6) | (bytes[++i] & 63)) }
      else { out += String.fromCharCode(((b & 15) << 12) | ((bytes[++i] & 63) << 6) | (bytes[++i] & 63)) }
    }
    return out
  }

  function hexToBytes(str) {
    var out = []
    for (var i = 0; i < str.length; i += 2) out.push(parseInt(str.substr(i, 2), 16) || 0)
    return out
  }

  function bytesToHex(bytes) {
    var out = ''
    for (var i = 0; i < bytes.length; i++) {
      var h = (bytes[i] & 255).toString(16)
      out += h.length === 1 ? '0' + h : h
    }
    return out
  }

  globalThis.__lxBufferFrom = function (input, enc) {
    var e = String(enc || 'utf8').toLowerCase()
    if (typeof input === 'string') {
      if (e === 'hex') return __lxWrap(hexToBytes(input))
      if (e === 'base64') return __lxWrap(b64ToBytes(input))
      return __lxWrap(utf8ToBytes(input))
    }
    if (input && input.__bytes) return __lxWrap(input.__bytes.slice())
    if (Object.prototype.toString.call(input) === '[object Array]') return __lxWrap(input.slice())
    return __lxWrap([])
  }

  globalThis.__lxBufferToString = function (buf, enc) {
    var bytes = buf && buf.__bytes ? buf.__bytes : (buf || [])
    var e = String(enc || 'utf8').toLowerCase()
    if (e === 'hex') return bytesToHex(bytes)
    if (e === 'base64') return bytesToB64(bytes)
    return bytesToUtf8(bytes)
  }

  globalThis.__lxToB64 = function (buf) {
    var bytes = buf && buf.__bytes ? buf.__bytes : (buf || [])
    return bytesToB64(bytes)
  }

  globalThis.__lxFromB64 = function (str) {
    return __lxWrap(b64ToBytes(str))
  }

  // 简化版 Buffer：保留字节数组 + toString/length，够脚本常规用法
  globalThis.__lxWrap = function (bytes) {
    return {
      __bytes: bytes,
      length: bytes.length,
      toString: function (enc) { return __lxBufferToString(this, enc) },
      toJSON: function () { return { type: 'Buffer', data: bytes } }
    }
  }
})()
