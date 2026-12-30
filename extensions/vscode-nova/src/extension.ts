import * as vscode from 'vscode';
import * as http from 'http';
import * as crypto from 'crypto';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';

const PROTOCOL_VERSION = 1;
const MAX_BODY_BYTES = 64 * 1024;

interface BridgeInfo {
  protocol: number;
  port: number;
  token: string;
  pid: number;
}

class HttpError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

let output: vscode.OutputChannel | undefined;
let server: http.Server | undefined;
let infoFile: string | undefined;
let infoToken: string | undefined;

function log(line: string): void {
  output?.appendLine(line);
  console.log(`[nova-bridge] ${line}`);
}

function bridgeConfigDir(): string {
  const override = process.env.NOVA_VSCODE_BRIDGE_DIR;
  if (override && override.trim()) return path.resolve(override.trim());
  const home = os.homedir();
  if (process.platform === 'win32') {
    return path.join(process.env.APPDATA || path.join(home, 'AppData', 'Roaming'), 'nova-studio');
  }
  if (process.platform === 'darwin') {
    return path.join(home, 'Library', 'Application Support', 'nova-studio');
  }
  // Use ~/.config explicitly even under Flatpak (where XDG_CONFIG_HOME differs)
  // so the host Nova Studio app reads the same file the extension writes.
  return path.join(home, '.config', 'nova-studio');
}

function configuredPort(): number {
  const env = process.env.NOVA_VSCODE_BRIDGE_PORT;
  if (env !== undefined && env.trim() !== '') {
    const parsed = Number(env);
    if (Number.isInteger(parsed) && parsed >= 0 && parsed <= 65535) return parsed;
  }
  const configured = vscode.workspace.getConfiguration('novaBridge').get<number>('port', 0);
  if (typeof configured === 'number' && Number.isInteger(configured) && configured >= 0 && configured <= 65535) {
    return configured;
  }
  return 0;
}

function workspaceFolderPaths(): string[] {
  return (vscode.workspace.workspaceFolders || []).map(folder => path.normalize(folder.uri.fsPath));
}

function isInsideFolder(filePath: string, folder: string): boolean {
  const relative = path.relative(folder, filePath);
  return relative === '' || (!relative.startsWith('..') && !path.isAbsolute(relative));
}

function relativeToWorkspace(filePath: string): string | null {
  for (const folder of workspaceFolderPaths()) {
    if (isInsideFolder(filePath, folder)) {
      return path.relative(folder, filePath) || '.';
    }
  }
  return null;
}

function resolveInputPath(raw: unknown): string {
  if (typeof raw !== 'string' || !raw.trim()) throw new HttpError(400, 'path is required');
  const value = raw.trim();
  if (value.includes('\0')) throw new HttpError(400, 'path contains a NUL byte');
  if (path.isAbsolute(value)) return path.normalize(value);
  const folder = workspaceFolderPaths()[0];
  if (!folder) throw new HttpError(400, 'relative paths need an open workspace folder');
  return path.normalize(path.join(folder, value));
}

function readJsonBody(req: http.IncomingMessage): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let size = 0;
    let tooLarge = false;
    req.on('data', (chunk: Buffer) => {
      if (tooLarge) return;
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        tooLarge = true;
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (tooLarge) {
        reject(new HttpError(413, 'request body too large'));
        return;
      }
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        const parsed: unknown = JSON.parse(Buffer.concat(chunks).toString('utf8'));
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
          reject(new HttpError(400, 'JSON object required'));
          return;
        }
        resolve(parsed as Record<string, unknown>);
      } catch {
        reject(new HttpError(400, 'invalid JSON body'));
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res: http.ServerResponse, status: number, payload: unknown): void {
  if (res.writableEnded) return;
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Cache-Control': 'no-store'
  });
  res.end(body);
}

function tokenMatches(header: string | string[] | undefined, token: string): boolean {
  if (typeof header !== 'string') return false;
  const actual = Buffer.from(header, 'utf8');
  const expected = Buffer.from(`Bearer ${token}`, 'utf8');
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

function listEditors(): Record<string, unknown> {
  const workspaceFolders = (vscode.workspace.workspaceFolders || []).map(folder => ({
    name: folder.name,
    path: folder.uri.fsPath,
    uri: folder.uri.toString()
  }));
  const editors: Array<Record<string, unknown>> = [];
  const groups = (vscode.window.tabGroups?.all || []) as any[];
  for (const group of groups) {
    for (const tab of (group.tabs || []) as any[]) {
      const input = tab.input;
      let file: string | null = null;
      let kind = 'other';
      if (input && input.uri && typeof input.uri.fsPath === 'string') {
        file = input.uri.fsPath;
        kind = input.uri.scheme === 'file' ? 'file' : String(input.uri.scheme || 'file');
      } else if (input && input.modified && typeof input.modified.fsPath === 'string') {
        file = input.modified.fsPath;
        kind = 'diff';
      } else if (input && input.terminal) {
        kind = 'terminal';
      }
      editors.push({
        label: String(tab.label ?? ''),
        file,
        relative: file ? relativeToWorkspace(path.normalize(file)) : null,
        kind,
        active: Boolean(tab.isActive),
        groupActive: Boolean(group.isActive),
        dirty: Boolean(tab.isDirty),
        viewColumn: typeof group.viewColumn === 'number' ? group.viewColumn : null
      });
    }
  }
  const activeEditor = vscode.window.activeTextEditor;
  const activeFile = activeEditor && activeEditor.document.uri.scheme === 'file'
    ? activeEditor.document.uri.fsPath
    : null;
  return {
    ok: true,
    workspaceFolders,
    editors,
    activeFile,
    visibleEditors: (vscode.window.visibleTextEditors || [])
      .filter(editor => editor.document.uri.scheme === 'file')
      .map(editor => editor.document.uri.fsPath)
  };
}

async function openFile(body: Record<string, unknown>): Promise<Record<string, unknown>> {
  const filePath = resolveInputPath(body.path);
  let stat: fs.Stats;
  try {
    stat = fs.statSync(filePath);
  } catch {
    throw new HttpError(404, `file not found: ${filePath}`);
  }
  if (!stat.isFile()) throw new HttpError(400, `not a file: ${filePath}`);
  let lineNumber: number | null = null;
  if (body.line !== undefined && body.line !== null) {
    if (typeof body.line !== 'number' || !Number.isFinite(body.line)) {
      throw new HttpError(400, 'line must be a number');
    }
    const line = Math.floor(body.line);
    if (line >= 1) lineNumber = line;
  }
  const document = await vscode.workspace.openTextDocument(vscode.Uri.file(filePath));
  const options: vscode.TextDocumentShowOptions = { preview: false };
  if (lineNumber !== null) {
    const zeroBased = Math.min(lineNumber - 1, Math.max(0, document.lineCount - 1));
    const position = new vscode.Position(zeroBased, 0);
    options.selection = new vscode.Range(position, position);
  }
  await vscode.window.showTextDocument(document, options);
  return { ok: true, opened: filePath, relative: relativeToWorkspace(filePath), line: lineNumber };
}

async function runTask(body: Record<string, unknown>): Promise<Record<string, unknown>> {
  if (typeof body.task !== 'string' || !body.task.trim()) throw new HttpError(400, 'task is required');
  const name = body.task.trim();
  const tasks = await vscode.tasks.fetchTasks();
  const task = tasks.find(candidate => candidate.name === name)
    || tasks.find(candidate => candidate.name.toLowerCase() === name.toLowerCase());
  if (!task) throw new HttpError(404, `no VS Code task named '${name}'`);
  const execution = await vscode.tasks.executeTask(task);
  return { ok: true, started: task.name, source: task.source || '', executionId: String((execution as any)?.id ?? '') };
}

function readDiagnostics(rawPath: unknown): Record<string, unknown> {
  const folders = workspaceFolderPaths();
  let filterFile: string | null = null;
  if (rawPath !== undefined && rawPath !== null && rawPath !== '') {
    filterFile = resolveInputPath(rawPath);
  }
  const items: Array<Record<string, unknown>> = [];
  const severities = ['error', 'warning', 'info', 'hint'];
  const all = vscode.languages.getDiagnostics();
  for (const [uri, diagnostics] of all) {
    if (!uri || uri.scheme !== 'file') continue;
    const fsPath = path.normalize(uri.fsPath);
    if (filterFile !== null) {
      if (fsPath !== filterFile) continue;
    } else if (folders.length > 0 && !folders.some(folder => isInsideFolder(fsPath, folder))) {
      continue;
    }
    for (const diagnostic of diagnostics) {
      const message = diagnostic.message;
      const range = diagnostic.range;
      let code: string | number | null = null;
      const rawCode: any = diagnostic.code;
      if (rawCode !== undefined && rawCode !== null) {
        code = typeof rawCode === 'object' && 'value' in rawCode ? String(rawCode.value) : String(rawCode);
      }
      items.push({
        file: fsPath,
        relative: relativeToWorkspace(fsPath),
        severity: severities[diagnostic.severity] || 'info',
        message,
        line: range ? range.start.line + 1 : 1,
        column: range ? range.start.character + 1 : 1,
        endLine: range ? range.end.line + 1 : 1,
        source: diagnostic.source || '',
        code
      });
    }
  }
  return {
    ok: true,
    file: filterFile,
    workspaceFolders: folders,
    count: items.length,
    diagnostics: items
  };
}

async function handleRequest(req: http.IncomingMessage, res: http.ServerResponse, token: string): Promise<void> {
  try {
    const remote = req.socket.remoteAddress || '';
    if (remote !== '127.0.0.1' && remote !== '::ffff:127.0.0.1' && remote !== '::1') {
      sendJson(res, 403, { ok: false, error: 'loopback only' });
      return;
    }
    if (!tokenMatches(req.headers.authorization, token)) {
      sendJson(res, 401, { ok: false, error: 'unauthorized' });
      return;
    }
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    const route = `${req.method || 'GET'} ${url.pathname}`;
    switch (route) {
      case 'GET /health':
        sendJson(res, 200, {
          ok: true,
          bridge: 'nova-studio',
          protocol: PROTOCOL_VERSION,
          pid: process.pid,
          workspaceFolders: workspaceFolderPaths()
        });
        return;
      case 'GET /editors':
        sendJson(res, 200, listEditors());
        return;
      case 'GET /diagnostics':
        sendJson(res, 200, readDiagnostics(url.searchParams.get('path')));
        return;
      case 'POST /diagnostics': {
        const body = await readJsonBody(req);
        sendJson(res, 200, readDiagnostics(body.path));
        return;
      }
      case 'POST /openFile': {
        const body = await readJsonBody(req);
        sendJson(res, 200, await openFile(body));
        return;
      }
      case 'POST /runTask': {
        const body = await readJsonBody(req);
        sendJson(res, 200, await runTask(body));
        return;
      }
      default:
        sendJson(res, 404, { ok: false, error: `unknown endpoint: ${route}` });
    }
  } catch (error) {
    if (error instanceof HttpError) {
      sendJson(res, error.status, { ok: false, error: error.message });
    } else {
      const message = error instanceof Error ? error.message : String(error);
      log(`request failed: ${message}`);
      sendJson(res, 500, { ok: false, error: message });
    }
  }
}

async function stopServer(): Promise<void> {
  const file = infoFile;
  const token = infoToken;
  infoFile = undefined;
  infoToken = undefined;
  if (file && token) {
    try {
      const current = JSON.parse(fs.readFileSync(file, 'utf8')) as Partial<BridgeInfo>;
      if (current && current.token === token) fs.unlinkSync(file);
    } catch {
      // Already gone or overwritten by a newer server instance.
    }
  }
  const currentServer = server;
  server = undefined;
  if (currentServer) {
    await new Promise<void>(resolve => currentServer.close(() => resolve()));
  }
}

async function startServer(): Promise<void> {
  await stopServer();
  const token = crypto.randomBytes(32).toString('hex');
  const port = configuredPort();
  const next = http.createServer((req, res) => {
    void handleRequest(req, res, token);
  });
  next.keepAliveTimeout = 5000;
  await new Promise<void>((resolve, reject) => {
    const onError = (error: Error) => reject(error);
    next.once('error', onError);
    next.listen(port, '127.0.0.1', () => {
      next.removeListener('error', onError);
      resolve();
    });
  });
  const address = next.address();
  if (!address || typeof address === 'string') {
    next.close();
    throw new Error('loopback server did not report a TCP port');
  }
  const dir = bridgeConfigDir();
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, 'vscode-bridge.json');
  const info: BridgeInfo = { protocol: PROTOCOL_VERSION, port: address.port, token, pid: process.pid };
  fs.writeFileSync(file, `${JSON.stringify(info, null, 2)}\n`, { mode: 0o600 });
  try {
    fs.chmodSync(file, 0o600);
  } catch {
    // Best effort on filesystems without POSIX permissions.
  }
  server = next;
  infoFile = file;
  infoToken = token;
  log(`listening on 127.0.0.1:${address.port}; wrote ${file}`);
}

async function showStatus(): Promise<void> {
  if (server && infoFile && infoToken) {
    const address = server.address();
    const port = address && typeof address !== 'string' ? address.port : 0;
    vscode.window.showInformationMessage(`Nova Studio bridge is running on 127.0.0.1:${port} (${infoFile}).`);
  } else {
    vscode.window.showWarningMessage('Nova Studio bridge is not running.');
  }
}

export async function activate(context: vscode.ExtensionContext): Promise<void> {
  output = vscode.window.createOutputChannel('Nova Studio Bridge');
  context.subscriptions.push(output);
  context.subscriptions.push(vscode.commands.registerCommand('novaBridge.showStatus', showStatus));
  context.subscriptions.push(vscode.commands.registerCommand('novaBridge.restart', async () => {
    await startServer();
    await showStatus();
  }));
  context.subscriptions.push(vscode.workspace.onDidChangeConfiguration(event => {
    if (event.affectsConfiguration('novaBridge.port')) {
      startServer().catch(error => log(`restart failed: ${error instanceof Error ? error.message : String(error)}`));
    }
  }));
  try {
    await startServer();
  } catch (error) {
    log(`cannot start loopback server: ${error instanceof Error ? error.message : String(error)}`);
    vscode.window.showWarningMessage('Nova Studio bridge could not start its loopback server. See the "Nova Studio Bridge" output channel.');
  }
}

export async function deactivate(): Promise<void> {
  await stopServer();
}
