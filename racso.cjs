#!/usr/bin/env node
'use strict';

const net = require('node:net');
const os = require('node:os');
const path = require('node:path');

const RUNTIME_DIR = path.join(os.homedir(), '.racso-player');
const SOCKET_PATH = path.join(RUNTIME_DIR, 'control.sock');
const SHOTS_DIR = path.join(RUNTIME_DIR, 'shots');
const CONNECT_TIMEOUT_MS = 12000;

function printHelp() {
  const lines = [
    'racso.cjs — Racso Player 本机 AI 操控 CLI（仅限显式开启的当前本地 HTML 会话）',
    '',
    '用法:',
    '  node racso.cjs <命令> [参数] [--json]',
    '',
    '命令:',
    '  help                              显示本帮助说明',
    '  status                            查看当前会话状态、视口尺寸与快照元素数',
    '  snapshot                          获取当前可见元素编号与可见文字（自动排除密码与文件字段）',
    '  click <编号>                      点击 snapshot 中的元素编号',
    '  key <按键>                        向页面发送普通按键（Enter/Escape/Tab/Space/Arrow*/单字符等）',
    '  fill <编号> <文本>                向普通文本输入框/textarea 填入内容（禁止密码/文件字段）',
    '  scroll <方向> [像素]              滚动页面：up | down | left | right | top | bottom',
    '  scroll <dx> <dy>                  按相对偏移像素滚动页面',
    '  shot                              截取当前页面并保存到固定安全目录',
    '',
    '安全边界:',
    '  - 默认关闭；需在 Racso Player 菜单「AI 操控 → 开启当前本地 HTML 会话」手动开启',
    '  - 仅支持本地 .html/.htm，不支持外部网页；切换文件、页面导航或关闭窗口会自动停止',
    '  - 仅通过本机 0600 Unix Socket 通信，无网络端口，不提供任意 JS/Shell/密码/文件字段访问',
    `  - Socket 路径: ${SOCKET_PATH}`,
    `  - 固定截图目录: ${SHOTS_DIR}`,
  ];
  process.stdout.write(`${lines.join('\n')}\n`);
}

function parseCli(argv) {
  let jsonOutput = false;
  const positional = [];

  for (const arg of argv) {
    if (arg === '--json') {
      jsonOutput = true;
    } else {
      positional.push(arg);
    }
  }

  return { jsonOutput, positional };
}

function buildRequest(positional) {
  const cmd = (positional[0] || '').toLowerCase();

  if (!cmd || cmd === 'help' || cmd === '-h' || cmd === '--help') {
    return { help: true };
  }

  switch (cmd) {
    case 'status':
      return { cmd: 'status', params: {} };

    case 'snapshot':
      return { cmd: 'snapshot', params: {} };

    case 'click': {
      const id = Number(positional[1]);
      if (!Number.isInteger(id) || id < 1) {
        throw new Error('用法: node racso.cjs click <正整数编号>');
      }
      return { cmd: 'click', params: { id } };
    }

    case 'key': {
      const key = positional[1];
      if (!key) {
        throw new Error('用法: node racso.cjs key <按键名，例如 Enter / Space / ArrowRight / a>');
      }
      return { cmd: 'key', params: { key } };
    }

    case 'fill': {
      const id = Number(positional[1]);
      if (!Number.isInteger(id) || id < 1 || positional.length < 3) {
        throw new Error('用法: node racso.cjs fill <正整数编号> <普通文本>');
      }
      const text = positional.slice(2).join(' ');
      return { cmd: 'fill', params: { id, text } };
    }

    case 'scroll': {
      const first = positional[1];
      if (!first) {
        throw new Error('用法: node racso.cjs scroll <up|down|left|right|top|bottom> [像素] 或 scroll <dx> <dy>');
      }
      const dirs = new Set(['up', 'down', 'left', 'right', 'top', 'bottom']);
      if (dirs.has(first.toLowerCase())) {
        const amount = positional[2] !== undefined ? Number(positional[2]) : undefined;
        if (positional[2] !== undefined && !Number.isFinite(amount)) {
          throw new Error('scroll 像素参数必须是数字。');
        }
        return { cmd: 'scroll', params: { direction: first.toLowerCase(), amount } };
      }
      const dx = Number(first);
      const dy = Number(positional[2]);
      if (!Number.isFinite(dx) || !Number.isFinite(dy)) {
        throw new Error('scroll 偏移模式需要两个数字参数：scroll <dx> <dy>');
      }
      return { cmd: 'scroll', params: { dx, dy } };
    }

    case 'shot':
    case 'screenshot':
      return { cmd: 'shot', params: {} };

    default:
      throw new Error(`未知命令 "${positional[0]}"。运行 "node racso.cjs help" 查看支持的命令。`);
  }
}

function sendUnixRequest(request) {
  return new Promise((resolve, reject) => {
    const client = net.createConnection({ path: SOCKET_PATH });
    let raw = '';
    let settled = false;

    const done = (err, val) => {
      if (settled) return;
      settled = true;
      client.destroy();
      if (err) reject(err);
      else resolve(val);
    };

    client.setTimeout(CONNECT_TIMEOUT_MS, () => {
      done(new Error('等待 Racso Player 响应超时。'));
    });

    client.on('connect', () => {
      client.write(`${JSON.stringify(request)}\n`);
    });

    client.on('data', (chunk) => {
      raw += chunk.toString('utf8');
      const nl = raw.indexOf('\n');
      if (nl === -1) return;
      try {
        const parsed = JSON.parse(raw.slice(0, nl));
        done(null, parsed);
      } catch {
        done(new Error('Racso Player 返回了无法解析的响应。'));
      }
    });

    client.on('end', () => {
      if (!settled) {
        if (raw.trim()) {
          try {
            done(null, JSON.parse(raw.trim()));
          } catch {
            done(new Error('连接已关闭且响应不完整。'));
          }
        } else {
          done(new Error('Racso Player 已关闭当前控制连接。'));
        }
      }
    });

    client.on('error', (err) => {
      if (err && (err.code === 'ENOENT' || err.code === 'ECONNREFUSED')) {
        done(
          new Error(
            '未检测到已开启的 Racso Player AI 控制会话。请先在 Racso Player 中打开本地 HTML，并在菜单「AI 操控 → 开启当前本地 HTML 会话」中手动启用。'
          )
        );
        return;
      }
      done(new Error(`连接本地 Socket 失败：${err.message}`));
    });
  });
}

function formatHuman(cmd, data) {
  if (cmd === 'snapshot') {
    const out = [
      data.notice,
      `标题: ${data.title || '(无标题)'}  视口: ${data.viewport.width}×${data.viewport.height}  滚动: (${data.scroll.x}, ${data.scroll.y}/${data.scroll.maxY})`,
      '',
      `可见元素 (${data.elements.length}):`,
    ];
    for (const el of data.elements) {
      const kind = el.type ? `${el.tag}[type=${el.type}]` : el.role ? `${el.tag}[role=${el.role}]` : el.tag;
      const parts = [`[${el.id}] <${kind}>`];
      if (el.text) parts.push(`"${el.text}"`);
      if (el.value) parts.push(`value="${el.value}"`);
      if (el.disabled) parts.push('(disabled)');
      parts.push(`@(${el.rect.x},${el.rect.y} ${el.rect.w}×${el.rect.h})`);
      out.push(`  ${parts.join(' ')}`);
    }
    if (data.text && data.text.length > 0) {
      out.push('', `可见文字 (${data.text.length}):`);
      for (const line of data.text) {
        out.push(`  - ${line}`);
      }
    }
    return out.join('\n');
  }

  if (cmd === 'status') {
    return [
      `状态: 已开启`,
      `文件: ${data.file}`,
      `标题: ${data.title || '(无标题)'}`,
      `视口: ${data.viewport.width}×${data.viewport.height}`,
      `滚动: (${data.scroll.x}, ${data.scroll.y})`,
      `当前快照元素数: ${data.snapshotElements}`,
      `Socket: ${data.socket}`,
      `截图目录: ${data.shotsDir}`,
    ].join('\n');
  }

  if (cmd === 'shot' || cmd === 'screenshot') {
    return `已保存截图: ${data.path} (${data.width}×${data.height})`;
  }

  if (cmd === 'click') {
    return `已点击 #${data.clicked} <${data.tag}>${data.label ? ` "${data.label}"` : ''} @ (${data.x}, ${data.y})`;
  }

  if (cmd === 'key') {
    return `已发送按键: ${data.key} (${data.keyCode})`;
  }

  if (cmd === 'fill') {
    return `已填入 #${data.filled} <${data.tag}> (${data.length} 字符)`;
  }

  if (cmd === 'scroll') {
    return `已滚动至 (${data.scrollX}, ${data.scrollY} / ${data.maxY})`;
  }

  return JSON.stringify(data, null, 2);
}

async function main() {
  const { jsonOutput, positional } = parseCli(process.argv.slice(2));
  let req;
  try {
    req = buildRequest(positional);
  } catch (err) {
    if (jsonOutput) process.stdout.write(JSON.stringify({ok:false,error:err.message})+"\n");
    else process.stderr.write(`${err.message}\n`);
    process.exit(2);
  }

  if (req.help) {
    printHelp();
    return;
  }

  try {
    const res = await sendUnixRequest(req);
    if (!res || !res.ok) {
      const message = (res && res.error) || '执行失败。';
      if (jsonOutput) {
        process.stdout.write(`${JSON.stringify({ ok: false, error: message }, null, 2)}\n`);
      } else {
        process.stderr.write(`错误: ${message}\n`);
      }
      process.exit(1);
    }

    if (jsonOutput) {
      process.stdout.write(`${JSON.stringify(res, null, 2)}\n`);
    } else {
      process.stdout.write(`${formatHuman(req.cmd, res.data)}\n`);
    }
  } catch (err) {
    if (jsonOutput) {
      process.stdout.write(`${JSON.stringify({ ok: false, error: err.message }, null, 2)}\n`);
    } else {
      process.stderr.write(`错误: ${err.message}\n`);
    }
    process.exit(1);
  }
}

main();
