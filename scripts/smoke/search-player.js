// Checks the lookup filters (text:, ench:/data:/custom:, ct:, at:/box:/cr:/#worldedit, a:!, #oldest) and a ct:
// rollback on a real Paper server with a real protocol client (a mineflayer bot): chat, commands and container
// clicks only a player makes, and #worldedit, which needs a player's selection.
//
//     npm install mineflayer            (in a scratch folder, not in this repository)
//     node search-player.js <server-dir> <java> <minecraft-version> <port>
//
// <server-dir> holds paper.jar, eula.txt, plugins/Hawkeye.jar, plugins/WorldEdit.jar, a flat overworld
// (level-type=minecraft:flat) and a server.properties with online-mode=false, white-list=false and the given port.
// Exit status 0 when every check passed; the report is <server-dir>/e2e-report.txt, the console log
// <server-dir>/e2e-console.log and every command with its replies (chat components as HTML)
// <server-dir>/e2e-transcript.json.
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');
const mineflayer = require('mineflayer');

const [serverDir, java, version, port] = process.argv.slice(2);
const NAME = 'HawkBot';
const consoleLines = [];
const chat = [];        // {text, html}
const results = [];
const transcript = [];  // {section, who, command, replies: [{text, html}], check}
let failed = false;

function check(name, ok, detail) {
  results.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`);
  if (!ok) failed = true;
  return ok;
}
const sleep = ms => new Promise(r => setTimeout(r, ms));

// prismarine-chat's toHTML throws on some components (a number where it expects text); fall back to plain text.
const html = message => {
  try {
    return message.toHTML();
  } catch {
    return message.toString().replace(/[&<>]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' })[c]);
  }
};
async function until(what, predicate, timeoutMs = 30000) {
  const end = Date.now() + timeoutMs;
  while (Date.now() < end) {
    const value = predicate();
    if (value) return value;
    await sleep(100);
  }
  throw new Error('timed out waiting for ' + what);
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
  let section = 'setup';

  // A command as the bot: its replies are the chat lines that arrive until the chat is quiet for a second.
  async function say(command, expect, waitFor) {
    const mark = chat.length;
    bot.chat(command);
    await until('a reply to ' + command, () => chat.length > mark, 15000).catch(() => null);
    if (waitFor) {
      await until(waitFor, () => chat.slice(mark).some(m => m.text.includes(waitFor)), 60000).catch(() => null);
    }
    let seen = chat.length;
    for (let quiet = 0; quiet < 10; quiet++) {
      await sleep(150);
      if (chat.length !== seen) {
        seen = chat.length;
        quiet = 0;
      }
    }
    const replies = chat.slice(mark);
    const text = replies.map(m => m.text).join('\n');
    const entry = { section, who: NAME, command, replies, check: null };
    transcript.push(entry);
    if (expect) {
      const ok = expect(text, replies);
      entry.check = ok ? 'PASS' : 'FAIL';
      check(`${command}`, ok, replies.map(m => m.text).join(' | ').slice(0, 400));
    }
    return text;
  }

  // A console command: its replies are the console lines that follow within two and a half seconds.
  async function consoleSay(command, expect) {
    const from = consoleLines.length;
    run(command);
    await sleep(2500);
    const replies = consoleLines.slice(from).filter(line => !line.includes('HawkBot issued server command'))
        .map(line => ({ text: line.replace(/^\[[^\]]*\] \[[^\]]*\]: /, ''), html: null }));
    const entry = { section, who: 'console', command, replies, check: null };
    transcript.push(entry);
    if (expect) {
      const text = replies.map(r => r.text).join('\n');
      const ok = expect(text);
      entry.check = ok ? 'PASS' : 'FAIL';
      check(`console: ${command}`, ok, text.slice(0, 400));
    }
  }

  // The event lines of a lookup reply (those with a location), and whether each contains a text.
  const events = text => text.split('\n').filter(line => /\(-?\d+\/-?\d+\/-?\d+\/world\)/.test(line));
  const all = (text, needle) => events(text).length > 0 && events(text).every(line => line.includes(needle));
  const none = (text, needle) => events(text).every(line => !line.includes(needle));
  // Diamonds taken out minus diamonds put back, over a reply's events.
  const netTaken = text => events(text).reduce((sum, line) => {
    const match = line.match(/(removed|added) (\d+)x diamond /);
    return match ? sum + (match[1] === 'removed' ? 1 : -1) * Number(match[2]) : sum;
  }, 0);

  try {
    await until('server start', () => consoleHas('Done ('), 300000);
    bot = mineflayer.createBot({ host: '127.0.0.1', port: Number(port), username: NAME, version, auth: 'offline' });
    bot.on('message', message => chat.push({ text: message.toString(), html: html(message) }));
    bot.on('kicked', reason => consoleLines.push('BOT KICKED ' + JSON.stringify(reason)));
    bot.on('error', error => consoleLines.push('BOT ERROR ' + error));
    await new Promise((resolve, reject) => {
      bot.once('spawn', resolve);
      bot.once('end', () => reject(new Error('bot ended before spawn')));
    });
    run(`op ${NAME}`);
    run(`gamemode survival ${NAME}`);
    run(`clear ${NAME}`);
    // A reused world: the bot rejoins with the last run's items, and Hawkeye snapshots that inventory at
    // join. Wait past the purge age so the purge clears the snapshot too.
    await sleep(2500);
    run('hawkeye purge t:1s');
    await sleep(3000);
    const feet = bot.entity.position.floored();
    const chest = feet.offset(2, 0, 0);
    const barrel = feet.offset(-2, 0, 0);
    const at = p => `${p.x},${p.y},${p.z}`;
    const swordNbt = '{Slot:1b,id:"minecraft:diamond_sword",count:1,components:{"minecraft:custom_name":\'"Excalibur"\','
        + '"minecraft:enchantments":{levels:{"minecraft:sharpness":5}},"minecraft:custom_data":{tier:"legendary"}}}';
    // A world kept from an earlier run still has both blocks, and setblock refuses to set a block to itself.
    run(`setblock ${chest.x} ${chest.y} ${chest.z} minecraft:air`);
    run(`setblock ${barrel.x} ${barrel.y} ${barrel.z} minecraft:air`);
    run(`setblock ${chest.x} ${chest.y} ${chest.z} minecraft:chest{Items:[{Slot:0b,id:"minecraft:diamond",count:16},`
        + `${swordNbt},{Slot:2b,id:"minecraft:iron_sword",count:1}]}`);
    run(`setblock ${barrel.x} ${barrel.y} ${barrel.z} minecraft:barrel{Items:[{Slot:0b,id:"minecraft:diamond",count:16}]}`);
    await sleep(1500);

    // 1. What the bot does: chat, a command, and withdrawals from a chest and a barrel.
    bot.chat('selling DIAMONDS at spawn, cheap');
    await sleep(400);
    bot.chat('good game everyone');
    await sleep(400);
    bot.chat('/me waves');
    await sleep(800);
    const items = bot.registry.itemsByName;
    let window = await bot.openContainer(bot.blockAt(chest));
    await window.withdraw(items.diamond.id, null, 5);
    await window.withdraw(items.diamond_sword.id, null, 1);
    await window.withdraw(items.iron_sword.id, null, 1);
    window.close();
    await sleep(800);
    window = await bot.openContainer(bot.blockAt(barrel));
    await window.withdraw(items.diamond.id, null, 3);
    window.close();
    await sleep(2000);
    check('the bot holds what it took', bot.inventory.items().map(i => `${i.count}x ${i.name}`).sort().join(', ')
        === '1x diamond_sword, 1x iron_sword, 8x diamond', bot.inventory.items().map(i => `${i.count}x ${i.name}`).join(', '));

    section = 'text';
    await say(`/he lookup text:diamonds a:chat u:${NAME} t:10m`,
        t => all(t, 'selling DIAMONDS at spawn') && events(t).length === 1);
    // a:chat, because the lookup command itself is logged and contains the text too.
    await say(`/he lookup text:"good game" a:chat u:${NAME} t:10m`,
        t => events(t).length === 1 && all(t, 'good game everyone'));
    await say(`/he lookup text:/waves$/ u:${NAME} t:10m`, t => all(t, '/me waves'));
    await say('/he lookup text:/a(?=b)/', t => t.includes('a(?=b)'));
    await say('/he lookup text:hi name:excalibur', t => t.includes('text:') && t.includes('name:'));

    section = 'items';
    await say(`/he lookup ench:sharpness>=5 t:10m`, t => events(t).length === 1 && all(t, 'diamond_sword'));
    await say(`/he lookup name:excalibur ench:sharpness=4 t:10m`, t => events(t).length === 0);
    await say(`/he lookup data:legendary t:10m`, t => events(t).length === 1 && all(t, 'diamond_sword'));
    await say(`/he lookup custom:no a:-container t:10m`,
        t => events(t).length === 3 && none(t, 'diamond_sword') && t.includes('iron_sword'));

    // Mineflayer sometimes withdraws by taking the whole stack and putting the rest back, which logs a
    // removal of 16 and a deposit of the remainder, so the checks count diamonds taken net of returns.
    section = 'containers';
    await say(`/he lookup i:diamond a:-container t:10m`, t => events(t).length === 2);
    await say(`/he lookup i:diamond a:-container ct:chest t:10m`,
        t => events(t).length === 1 && all(t, 'removed') && all(t, 'x diamond') && all(t, `(${chest.x}/${chest.y}/${chest.z}/world)`));
    await say(`/he lookup i:diamond a:-container ct:barrel t:10m`,
        t => events(t).length === 1 && all(t, 'removed') && all(t, 'x diamond') && all(t, `(${barrel.x}/${barrel.y}/${barrel.z}/world)`));
    await say(`/he lookup ct:chest a:chat t:10m`, t => t.includes('ct:'));

    section = 'areas';
    const atChest = `(${chest.x}/${chest.y}/${chest.z}/world)`;
    const atBarrel = `(${barrel.x}/${barrel.y}/${barrel.z}/world)`;
    const chestEvents = t => all(t, atChest) && netTaken(t) === 5 && t.includes('iron_sword') && t.includes('diamond_sword');
    await say(`/he lookup at:${at(chest)} t:10m`, chestEvents);
    await say(`/he lookup box:${barrel.x - 1},${barrel.y - 1},${barrel.z - 1},${barrel.x + 1},${barrel.y + 1},${barrel.z + 1} t:10m`,
        t => all(t, atBarrel) && netTaken(t) === 3);
    await say(`/he lookup r:1@${at(chest)} t:10m`, chestEvents);
    await say('/he lookup cr:0 a:-container t:10m', t => events(t).length >= 1);
    await say('/he lookup #we t:10m', t => t.toLowerCase().includes('selection'));
    await say(`//pos1 ${at(chest)}`);
    await say(`//pos2 ${at(chest.offset(0, 1, 0))}`);
    await say('/he lookup #worldedit t:10m', chestEvents);

    section = 'actions';
    await say(`/he lookup u:${NAME} t:10m #count`);
    await say(`/he lookup a:!chat,!command u:${NAME} t:10m`,
        t => events(t).length > 0 && none(t, 'selling') && none(t, 'good game') && none(t, '/me'));
    await say(`/he lookup a:chat,!chat t:10m`, t => t.includes('a:'));
    await say(`/he lookup u:${NAME} a:chat t:10m #oldest`, t => {
      const lines = events(t);
      return lines.length === 2 && lines[0].includes('selling') && lines[1].includes('good game');
    });
    await say(`/he lookup u:${NAME} a:chat t:10m`, t => {
      const lines = events(t);
      return lines.length === 2 && lines[0].includes('good game') && lines[1].includes('selling');
    });

    section = 'console';
    await consoleSay(`hawkeye lookup at:${at(chest)} t:10m`, t => t.includes('w:'));
    await consoleSay(`hawkeye lookup at:${at(chest)} w:world t:10m`,
        t => t.includes('x diamond (') && t.includes('diamond_sword') && !t.includes(`(${barrel.x}/`));
    await consoleSay('hawkeye purge t:30d ct:chest', t => t.includes('Purge takes one age'));

    section = 'rollback';
    await consoleSay(`data get block ${chest.x} ${chest.y} ${chest.z} Items[0].count`, t => t.includes(': 11'));
    await consoleSay(`data get block ${barrel.x} ${barrel.y} ${barrel.z} Items[0].count`, t => t.includes(': 13'));
    // Every diamond event at the chest rolls back; the barrel's stay out of scope.
    await say(`/he rollback i:diamond ct:chest u:${NAME} t:10m`, t => t.includes('Finished the rollback'),
        'Finished the rollback');
    await sleep(1500);
    await consoleSay(`data get block ${chest.x} ${chest.y} ${chest.z} Items[0].count`, t => t.includes(': 16'));
    await consoleSay(`data get block ${barrel.x} ${barrel.y} ${barrel.z} Items[0].count`, t => t.includes(': 13'));

    section = 'errors';
    await consoleSay('hawkeye errors', t => t.includes('No error or crash report'));
  } catch (error) {
    check('scenario completed', false, String(error && error.stack || error));
  } finally {
    if (bot) bot.quit();
    run('stop');
    await new Promise(resolve => { server.once('exit', resolve); setTimeout(resolve, 60000); });
    fs.writeFileSync(path.join(serverDir, 'e2e-console.log'), consoleLines.join('\n'));
    const errors = consoleLines.filter(l => /hawkeye/i.test(l) && (l.includes('ERROR') || l.includes('Exception')));
    check('Hawkeye logged no ERROR or exception', errors.length === 0, errors.slice(0, 3).join(' / '));
    fs.writeFileSync(path.join(serverDir, 'e2e-transcript.json'), JSON.stringify(transcript, null, 1));
    const report = results.join('\n') + '\n' + (failed ? 'RESULT: FAILED' : 'RESULT: PASSED') + '\n';
    fs.writeFileSync(path.join(serverDir, 'e2e-report.txt'), report);
    console.log(report);
    process.exit(failed ? 1 : 0);
  }
}
main();
