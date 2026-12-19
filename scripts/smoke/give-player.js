// Checks /hawkeye give and the give button on a real Paper server with a real protocol client (a mineflayer bot),
// which the console-only scenarios of run.py cannot: the command is for players.
//
//     npm install mineflayer            (in a scratch folder, not in this repository)
//     node give-player.js <server-dir> <java> <minecraft-version> <port>
//
// <server-dir> holds paper.jar, eula.txt, plugins/Hawkeye.jar and a server.properties with online-mode=false,
// white-list=false and the given port. The bot joins as an operator, drops a named, enchanted sword and three
// fences, looks the drops up, runs the command of each line's give button and checks what it holds afterwards;
// then an unknown id, the console and a player without the permission. Exit status 0 when every check passed;
// the report is <server-dir>/e2e-report.txt and the console log <server-dir>/e2e-console.log.
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');
const mineflayer = require('mineflayer');

const [serverDir, java, version, port] = process.argv.slice(2);
const NAME = 'HawkBot';
const consoleLines = [];
const chat = [];        // {text, json}
const results = [];
let failed = false;

function check(name, ok, detail) {
  results.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`);
  if (!ok) failed = true;
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function until(what, predicate, timeoutMs = 30000) {
  const end = Date.now() + timeoutMs;
  while (Date.now() < end) {
    const value = predicate();
    if (value) return value;
    await sleep(100);
  }
  throw new Error('timed out waiting for ' + what);
}
function clicks(node, out = []) {
  if (node == null) return out;
  if (Array.isArray(node)) { node.forEach(n => clicks(n, out)); return out; }
  if (typeof node !== 'object') return out;
  const click = node.clickEvent || node.click_event;
  if (click) out.push(click.value || click.command);
  for (const key of ['extra', 'with']) clicks(node[key], out);
  return out;
}

async function main() {
  const server = spawn(java, ['-Xmx2G', '-jar', 'paper.jar', '--nogui'], { cwd: serverDir });
  let buffer = '';
  const onData = data => {
    buffer += data.toString();
    let index;
    while ((index = buffer.indexOf('\n')) >= 0) {
      consoleLines.push(buffer.slice(0, index).replace(/\x1b\[[0-9;]*m/g, ''));
      buffer = buffer.slice(index + 1);
    }
  };
  server.stdout.on('data', onData);
  server.stderr.on('data', onData);
  const run = command => server.stdin.write(command + '\n');
  const consoleHas = (text, from = 0) => consoleLines.slice(from).some(line => line.includes(text));
  let bot;
  try {
    await until('server start', () => consoleHas('Done ('), 300000);
    bot = mineflayer.createBot({ host: '127.0.0.1', port: Number(port), username: NAME, version, auth: 'offline' });
    bot.on('message', message => chat.push({ text: message.toString(), json: message.json }));
    bot.on('kicked', reason => consoleLines.push('BOT KICKED ' + JSON.stringify(reason)));
    bot.on('error', error => consoleLines.push('BOT ERROR ' + error));
    await new Promise((resolve, reject) => { bot.once('spawn', resolve); bot.once('end', () => reject(new Error('bot ended before spawn'))); });
    run(`op ${NAME}`);
    run(`gamemode survival ${NAME}`);
    run(`clear ${NAME}`);
    run('kill @e[type=item]');
    run('hawkeye purge t:1s');
    await sleep(3000);
    run(`give ${NAME} minecraft:diamond_sword[minecraft:custom_name='"Excalibur"',minecraft:enchantments={levels:{"minecraft:sharpness":5}}] 1`);
    run(`give ${NAME} minecraft:spruce_fence 3`);
    await until('items in the inventory', () => bot.inventory.items().length === 2);

    // 1. Drop both stacks as a player would (Q), then remove the item entities so nothing is picked up again.
    for (const item of bot.inventory.items()) {
      await bot.tossStack(item);
    }
    await until('an empty inventory', () => bot.inventory.items().length === 0);
    run('kill @e[type=item]');
    await sleep(1500);
    check('dropping empties the inventory', bot.inventory.items().length === 0);

    // 2. The lookup shows the drops with a give button whose click runs /hawkeye give <id>.
    let mark = chat.length;
    bot.chat(`/hawkeye lookup u:${NAME} a:drop t:10m`);
    const lines = await until('lookup lines', () => {
      const got = chat.slice(mark).filter(m => m.text.includes('dropped'));
      return got.length >= 2 ? got : null;
    });
    const sword = lines.find(m => m.text.includes('diamond_sword'));
    const fence = lines.find(m => m.text.includes('spruce_fence'));
    check('lookup lists the dropped sword with a give button', !!sword && sword.text.includes('[give]'), sword && sword.text);
    check('lookup lists the dropped fences with a give button', !!fence && fence.text.includes('3x spruce_fence [give]'), fence && fence.text);
    const swordGive = clicks(sword.json).find(c => c && c.startsWith('/hawkeye give '));
    const fenceGive = clicks(fence.json).find(c => c && c.startsWith('/hawkeye give '));
    check('the sword button is a run_command click', /^\/hawkeye give \d+ \S+$/.test(swordGive || ''), swordGive);
    check('the fence button is a run_command click', /^\/hawkeye give \d+ \S+$/.test(fenceGive || ''), fenceGive);
    check('each line gives its own event', swordGive !== fenceGive);

    // 3. Clicking (running the click's command) gives the items back, components included.
    mark = chat.length;
    bot.chat(swordGive);
    await until('the sword reply', () => chat.slice(mark).some(m => m.text.includes('Gave you 1x diamond_sword')));
    bot.chat(fenceGive);
    await until('the fence reply', () => chat.slice(mark).some(m => m.text.includes('Gave you 3x spruce_fence')));
    check('both gives are confirmed in chat', true, chat.slice(mark).map(m => m.text).join(' | '));
    await until('items back', () => bot.inventory.items().length === 2, 10000).catch(() => null);
    const names = bot.inventory.items().map(i => `${i.count}x ${i.name}`).sort().join(', ');
    check('the client sees both stacks', names === '1x diamond_sword, 3x spruce_fence', names);
    let from = consoleLines.length;
    run(`execute if items entity ${NAME} container.* minecraft:diamond_sword[minecraft:custom_name='"Excalibur"',minecraft:enchantments={levels:{"minecraft:sharpness":5}}] run say SWORD_COMPONENTS_OK`);
    run(`execute if items entity ${NAME} container.* minecraft:spruce_fence[minecraft:count=3] run say FENCE_COUNT_OK`);
    await sleep(2500);
    check('the server holds the sword with its name and enchantment', consoleHas('SWORD_COMPONENTS_OK', from));
    check('the server holds three fences', consoleHas('FENCE_COUNT_OK', from));
    check('the give is logged', consoleLines.some(l => l.includes(`${NAME} gave themselves 1x minecraft:diamond_sword`)));

    // 4. An id that is no event, and the console.
    mark = chat.length;
    bot.chat('/hawkeye give 12345');
    await until('the no-item reply', () => chat.slice(mark).some(m => m.text.includes('There is no item to give')));
    check('an unknown event is refused', true);
    from = consoleLines.length;
    run(swordGive.slice(1));
    await sleep(2500);
    check('the console is refused', consoleHas('Only players can do that', from));

    // 5. Without the permission nothing is given.
    run(`deop ${NAME}`);
    run(`clear ${NAME}`);
    await until('a cleared inventory', () => bot.inventory.items().length === 0);
    mark = chat.length;
    bot.chat(swordGive);
    await sleep(3000);
    check('a player without hawkeye.give gets nothing', bot.inventory.items().length === 0,
        chat.slice(mark).map(m => m.text).join(' | '));

    from = consoleLines.length;
    run('hawkeye errors');
    await sleep(2000);
    results.push('INFO hawkeye errors: ' + consoleLines.slice(from).join(' / '));
  } catch (error) {
    check('scenario completed', false, String(error && error.stack || error));
  } finally {
    if (bot) bot.quit();
    run('stop');
    await new Promise(resolve => { server.once('exit', resolve); setTimeout(resolve, 60000); });
    fs.writeFileSync(path.join(serverDir, 'e2e-console.log'), consoleLines.join('\n'));
    const errors = consoleLines.filter(l => /hawkeye/i.test(l) && (l.includes('ERROR') || l.includes('Exception')));
    check('Hawkeye logged no ERROR or exception', errors.length === 0, errors.slice(0, 3).join(' / '));
    const report = results.join('\n') + '\n' + (failed ? 'RESULT: FAILED' : 'RESULT: PASSED') + '\n';
    fs.writeFileSync(path.join(serverDir, 'e2e-report.txt'), report);
    console.log(report);
    process.exit(failed ? 1 : 0);
  }
}
main();
