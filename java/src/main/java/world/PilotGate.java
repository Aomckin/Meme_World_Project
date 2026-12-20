package world;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** Runs before both security chains. Existing CSRF, role and per-object checks still apply. */
@Order(SecurityProperties.DEFAULT_FILTER_ORDER - 1)
final class PilotGate extends OncePerRequestFilter {
    private static final Set<String> PAGES = Set.of("/", "/index.html", "/walk.html");
    private static final Set<String> ENTRY = Set.of("/api/login", "/api/register");
    private static final PathPatternRequestMatcher.Builder PATH = PathPatternRequestMatcher.withDefaults();
    private static final OrRequestMatcher DISABLED = new OrRequestMatcher(
        PATH.matcher("/api/agent/**"), PATH.matcher("/api/curation/**"), PATH.matcher("/study/**"));
    private final AuthenticationTrustResolverImpl trust = new AuthenticationTrustResolverImpl();
    private final boolean https;
    private final HttpSessionSecurityContextRepository sessions;

    PilotGate(boolean https, HttpSessionSecurityContextRepository sessions) {
        this.https = https;
        this.sessions = sessions;
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String peer = request.getRemoteAddr();
        if (request.isSecure() != https || !(https ? PilotAccess.privateAddress(peer) : "127.0.0.1".equals(peer))) {
            reject(response, 403, "不允许此连接。");
            return;
        }
        if (!https) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        boolean get = "GET".equals(request.getMethod());
        if (DISABLED.matches(request) && !(get && path.equals("/study/status"))) {
            reject(response, 403, "私网内测不开放委托策展或私人试展。");
            return;
        }
        boolean entry = get && path.equals("/api/gallery-mode") || "POST".equals(request.getMethod()) && ENTRY.contains(path);
        if (entry || trust.isAuthenticated(sessions.loadDeferredContext(request).get().getAuthentication())) {
            chain.doFilter(request, response);
        } else if (get && PAGES.contains(path)) {
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write(LOGIN);
        } else {
            reject(response, 401, "请刷新页面并登录独立内测馆。");
        }
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    // No untrusted values or external assets. Reload keeps the exhibition, walk and focus in the original URL.
    private static final String LOGIN = """
        <!doctype html>
        <html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>独立内测馆 · 迷因世界</title>
        <style>
          *{box-sizing:border-box}body{margin:0;background:#f1ede2;color:#24372c;font:16px/1.6 system-ui,sans-serif}
          main{margin:clamp(20px,9vh,96px) auto;width:min(92%,420px);background:#f9f6ec;border-top:5px solid #253e32;padding:clamp(20px,5vw,36px)}
          header{color:#836133;letter-spacing:.1em}h1{font:700 1.8rem/1.3 serif;margin:.5em 0}
          label,small{display:block;margin:12px 0}input,button{display:block;width:100%;padding:9px;font:inherit;color:inherit;border-radius:4px}
          input{margin-top:4px;background:#fffef9;border:1px solid #b6ae98}button{background:none;border:0;cursor:pointer}
          .primary{background:#253e32;color:#fff;margin-top:20px}button:disabled{opacity:.55}[role=alert]{color:#963f2c}
        </style></head><body><main>
        <header>迷因世界 · 独立内测馆</header>
        <form id="login-form" method="post">
          <h1>登录本馆</h1>
          <label>账号<input name="username" autocomplete="username" autocapitalize="none" spellcheck="false" required></label>
          <label>密码<input type="password" name="password" autocomplete="current-password" required></label>
          <div data-registration hidden>
            <small>账号用英文字母开头，3–24 位，可含数字、短横线和下划线。账号统一小写，将作为公开署名，不可更改。密码至少 12 个字符，最多 72 个 UTF-8 字节，暂不支持找回。</small>
            <label>确认密码<input type="password" name="confirmation" autocomplete="new-password" required disabled></label>
            <label>一次性邀请码<input type="password" name="invitation" autocomplete="off" placeholder="粘贴 32 位邀请码" required disabled></label>
          </div>
          <p role="alert"></p>
          <button type="submit" class="primary">登录</button>
          <button type="button" data-join>我有邀请码</button>
          <noscript>请启用 JavaScript 后重新打开本页。</noscript>
        </form></main>
        <script>
          const form = document.querySelector('#login-form');
          const {username, password, confirmation, invitation} = form.elements;
          const fields = form.querySelector('[data-registration]'), toggle = form.querySelector('[data-join]');
          const submit = form.querySelector('.primary'), error = form.querySelector('[role=alert]');
          toggle.onclick = () => {
            const join = fields.hidden;
            fields.hidden = confirmation.disabled = invitation.disabled = !join;
            password.autocomplete = join ? 'new-password' : 'current-password';
            form.querySelector('h1').textContent = join ? '接受邀请' : '登录本馆';
            submit.textContent = join ? '注册并入馆' : '登录';
            toggle.textContent = join ? '已有账号，返回登录' : '我有邀请码';
            password.value = confirmation.value = invitation.value = error.textContent = '';
            username.focus();
          };
          form.onsubmit = async event => {
            event.preventDefault();
            const join = !fields.hidden;
            if (join && password.value !== confirmation.value) {
              error.textContent = '两次输入的密码不一致。';
              return;
            }
            const body = {username:username.value.trim(), password:password.value};
            if (join) body.invitation = invitation.value.trim();
            submit.disabled = toggle.disabled = true;
            error.textContent = '';
            try {
              const response = await fetch(join ? '/api/register' : '/api/login', {
                method:'POST', headers:{'Content-Type':'application/json','X-World-Client':'java-mvp'}, body:JSON.stringify(body)
              });
              if (response.ok) {
                const destination = new URLSearchParams(location.search);
                if (join && location.pathname !== '/walk.html' && !destination.has('museum') && !destination.has('exhibition')) {
                  const member = await response.json();
                  location.replace('/?museum=' + encodeURIComponent(member.username));
                } else location.reload();
                return;
              }
              error.textContent = (await response.json()).message || '未能入馆，请检查输入。';
            } catch (failure) {
              error.textContent = '未收到入馆确认，请检查连接。若刚刚注册，请先尝试登录。';
            }
            submit.disabled = toggle.disabled = false;
          };
        </script></body></html>
        """;
}
