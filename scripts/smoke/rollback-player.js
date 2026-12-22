// Checks on a real Paper server what only a player's own clicks show (a mineflayer bot): a placed and broken shulker
// box and head keep what they hold through rollback and restore, a server stopped in the middle of a rollback
// returns nothing twice when the same rollback runs again, and a player's FastAsyncWorldEdit edit is recorded under
// their name. Also what a player's own container shows: a replaced barrel gives back its name without destroying what
// others put into the new one, and items that leave with a minecart are not taken by whoever has it open.
//
//     npm install mineflayer            (in a scratch folder, not in this repository)
//     node rollback-player.js <server-dir> <java> <minecraft-version> <port>
//
// <server-dir> holds paper.jar, eula.txt, plugins/Hawkeye.jar, plugins/ with FastAsyncWorldEdit, a flat overworld
// (level-type=minecraft:flat) and a server.properties with online-mode=false, white-list=false and the given port,
// and was started once, so both plugins have their config.yml. The script overwrites its permissions.yml: the bot is no
// operator, because FastAsyncWorldEdit's limits (fast-placement is one) do not apply to operators. The two config.yml
// are changed on the way and put back at the end.
// Exit status 0 when every check passed.
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');
const mineflayer = require('mineflayer');
const { Vec3 } = require('vec3');

const [serverDir, java, version, port] = process.argv.slice(2);
const NAME = 'HawkBot';
const lines = [];
const results = [];
let failed = false;
let server;
let bot;

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const run = command => server.stdin.write(command + '\n');

function check(name, ok, detail) {
  results.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`);
  console.log(results.at(-1));
  if (!ok) failed = true;
}

async function until(what, predicate, timeoutMs = 60000) {
  const end = Date.now() + timeoutMs;
  while (Date.now() < end) {
    const value = predicate();
    if (value) return value;
    await sleep(50);
  }
  throw new Error('timed out waiting for ' + what);
}

// A console command and the line that answers it.
async function ask(command, answer) {
  const from = lines.length;
  run(command);
  return until(`${answer} after ${command}`, () => lines.slice(from).find(line => answer.test(line)));
}

const originals = new Map();

function setting(file, pattern, replacement) {
  const target = path.join(serverDir, 'plugins', file);
  const text = fs.readFileSync(target, 'utf8');
  if (!originals.has(target)) originals.set(target, text);
  if (!pattern.test(text)) throw new Error(`${pattern} is not in ${file}`);
  fs.writeFileSync(target, text.replace(pattern, replacement));
}

async function start() {
  const from = lines.length;
  server = spawn(java, ['-Xmx2G', '-jar', 'paper.jar', '--nogui'], { cwd: serverDir });
  let buffer = '';
  server.stdout.on('data', data => {
    buffer += data.toString();
    const parts = buffer.split('\n');
    buffer = parts.pop();
    lines.push(...parts.map(line => line.replace(/\x1b\[[0-9;]*m/g, '')));
  });
  await until('server start', () => lines.slice(from).some(line => line.includes('Done (')), 300000);
  await ask('hawkeye status', /connected/);
}

async function stop() {
  const exit = new Promise(resolve => server.once('exit', resolve));
  run('stop');
  await Promise.race([exit, sleep(90000)]);
}

async function join() {
  bot = mineflayer.createBot({ host: '127.0.0.1', port: Number(port), username: NAME, version, auth: 'offline' });
  bot.on('error', error => lines.push('BOT ERROR ' + error));
  await new Promise((resolve, reject) => {
    bot.once('spawn', resolve);
    bot.once('end', () => reject(new Error('bot ended before spawn')));
  });
  bot.on('messagestr', message => lines.push('CHAT ' + message));
  run(`deop ${NAME}`);
}

// Waits until the block is (or is no longer) air on the server: the client sees its own clicks first.
async function untilAir(target, air) {
  for (let i = 0; i < 100; i++) {
    const reply = await ask(`execute if block ${at(target)} minecraft:air`, /Test (passed|failed)/);
    if (reply.includes('passed') === air) return;
    await sleep(100);
  }
  throw new Error(`the block at ${at(target)} is ${air ? 'not ' : ''}air`);
}

const at = p => `${p.x} ${p.y} ${p.z}`;

async function heldBlocks(feet) {
  const shulker = feet.offset(2, 0, 0);
  const head = feet.offset(2, 0, 2);
  run(`fill ${at(feet.offset(-3, 0, -3))} ${at(feet.offset(3, 3, 3))} minecraft:air`);
  // An earlier run left barrels here, and a click on one opens it instead of placing a block.
  run(`fill ${at(feet.offset(-3, -1, -3))} ${at(feet.offset(3, -1, 3))} minecraft:stone`);
  run(`clear ${NAME}`);
  run(`give ${NAME} minecraft:red_shulker_box[container=[{slot:9,item:{id:"minecraft:emerald",count:7}}]]`);
  run(`give ${NAME} minecraft:player_head[profile={name:"HawkHead",id:[I;1,2,3,4],properties:[{name:"textures",value:"e30="}]}]`);
  await until('the items', () => bot.inventory.items().length >= 2);
  await ask('hawkeye purge t:1s', /Purge done/);
  for (const [name, target] of [['red_shulker_box', shulker], ['player_head', head]]) {
    await bot.equip(bot.inventory.items().find(item => item.name === name), 'hand');
    await bot.placeBlock(bot.blockAt(target.offset(0, -1, 0)), new Vec3(0, 1, 0));
    await untilAir(target, false);
    run(`data modify storage hawkeye:player ${name} set from block ${at(target)}`);
  }
  const same = async step => {
    for (const [name, target] of [['red_shulker_box', shulker], ['player_head', head]]) {
      const reply = await ask(`data modify storage hawkeye:player ${name} set from block ${at(target)}`,
          /Nothing changed|Modified storage|not a block entity/);
      check(`${name} is as the player placed it after ${step}`, reply.includes('Nothing changed'), reply);
    }
  };
  await ask(`hawkeye rollback u:${NAME} a:place t:10m r:#world`, /Finished the rollback|Nothing to/);
  check('a rollback removes the placed blocks', (await ask(`execute if block ${at(shulker)} minecraft:air if block `
      + `${at(head)} minecraft:air`, /Test (passed|failed)/)).includes('passed'));
  await ask(`hawkeye restore u:${NAME} a:place t:10m r:#world`, /Finished the restore|Nothing to/);
  await same('a restore of the placement');
  await sleep(500);
  for (const target of [shulker, head]) {
    await bot.dig(bot.blockAt(target));
    await untilAir(target, true);
  }
  await ask(`hawkeye rollback u:${NAME} a:break t:10m r:#world`, /Finished the rollback|Nothing to/);
  await same('a rollback of the break');
}

// The bot replaces an empty barrel with a name by one of its own, someone else fills that, and it is rolled back.
async function replacedBarrel(feet) {
  const target = feet.offset(2, 0, -2);
  run(`setblock ${at(target)} minecraft:barrel{CustomName:'"Shop"'}`);
  run(`clear ${NAME}`);
  run(`give ${NAME} minecraft:barrel`);
  await until('the barrel', () => bot.inventory.items().some(item => item.name === 'barrel'));
  await sleep(1500);
  await ask('hawkeye purge t:1s', /Purge done/);
  await bot.dig(bot.blockAt(target));
  await untilAir(target, true);
  await bot.equip(bot.inventory.items().find(item => item.name === 'barrel'), 'hand');
  await bot.placeBlock(bot.blockAt(target.offset(0, -1, 0)), new Vec3(0, 1, 0));
  await untilAir(target, false);
  run(`item replace block ${at(target)} container.5 with minecraft:emerald 2`);
  await ask(`hawkeye rollback u:${NAME} a:block t:10m r:#world`, /Finished the rollback|Nothing to/);
  const reply = await ask(`data get block ${at(target)}`, /has the following block data|not a block entity/);
  check('a replaced barrel has its name back and what others put in', reply.includes('Shop')
      && /emerald/.test(reply) && /count: 2/.test(reply), reply);
  run(`setblock ${at(target)} minecraft:air`);
}

// The bot breaks half a double chest, puts diamonds into the other half, and someone else takes those. Within one
// second the event ids do not tell which came first, so only after a pause may the command be run twice.
async function rejoinedChest(feet, pause) {
  const left = feet.offset(2, 0, -2);
  const right = feet.offset(3, 0, -2);
  run(`setblock ${at(left)} minecraft:chest[facing=north,type=left]`);
  run(`setblock ${at(right)} minecraft:chest[facing=north,type=right]{Items:[{Slot:3b,id:"minecraft:diamond",count:10}]}`);
  run(`clear ${NAME}`);
  run(`give ${NAME} minecraft:diamond 10`);
  await until('the diamonds', () => bot.inventory.items().some(item => item.name === 'diamond'));
  await sleep(1500);
  await ask('hawkeye purge t:1s', /Purge done/);
  await bot.dig(bot.blockAt(right));
  await untilAir(right, true);
  run('kill @e[type=minecraft:item]');
  await sleep(pause);
  const window = await bot.openContainer(bot.blockAt(left));
  await window.deposit(bot.registry.itemsByName.diamond.id, null, 10);
  window.close();
  await sleep(500);
  const deposits = await ask(`hawkeye lookup u:${NAME} a:+container t:10m r:#world #count`, /Matching events: \d+|No /);
  check('the bot put diamonds into the half that was left', deposits.endsWith('Matching events: 1'), deposits);
  run(`data merge block ${at(left)} {Items:[]}`);
  for (let i = 0; i < (pause ? 2 : 1); i++) {
    await ask(`hawkeye rollback u:${NAME} t:10m r:#world`, /Finished the rollback|Nothing to/);
  }
  const reply = await ask(`data get block ${at(right)}`, /has the following block data|not a block entity/);
  check(`the half that comes back keeps its own diamonds, ${pause ? 'also the second time' : 'whatever the ids say'}`,
      /count: 10/.test(reply), reply);
  run(`fill ${at(left)} ${at(right)} minecraft:air`);
  run('kill @e[type=minecraft:item]');
}

// A minecart is destroyed while the bot has it open.
async function openMinecart(feet) {
  const target = feet.offset(2, 0, 0);
  await ask('hawkeye purge t:1s', /Purge done/);
  run(`summon minecraft:chest_minecart ${at(target)} {Items:[{Slot:0b,id:"minecraft:diamond",count:9}]}`);
  const cart = await until('the minecart', () => Object.values(bot.entities)
      .find(entity => entity.name === 'chest_minecart'));
  await bot.openEntity(cart);
  const closed = new Promise(resolve => bot.once('windowClose', resolve));
  run('damage @e[type=minecraft:chest_minecart,limit=1] 100 minecraft:lava');
  await Promise.race([closed, sleep(5000)]);
  await sleep(500);
  const reply = await ask(`hawkeye lookup u:${NAME} a:container t:10m r:#world #count`, /Matching events: \d+|No /);
  check('what a destroyed minecart drops is not taken by its viewer', !/Matching events: [1-9]/.test(reply), reply);
  run('kill @e[type=minecraft:item]');
}

// Marks 4x4x4 blocks of air as the bot, fills them as the bot, and compares what Hawkeye recorded.
async function edit(feet, material, answer, recorded, name) {
  await ask('hawkeye purge t:1s', /Purge done/);
  const say = async (command, reply) => {
    const from = lines.length;
    bot.chat(command);
    await until(`${reply} after ${command}`, () => lines.slice(from).find(line => reply.test(line)));
  };
  const corner = p => at(p).replaceAll(' ', ',');
  await say(`//pos1 ${corner(feet.offset(4, 0, 4))}`, /CHAT .*position (already )?set/i);
  await say(`//pos2 ${corner(feet.offset(7, 3, 7))}`, /CHAT .*position (already )?set/i);
  await say(`//set minecraft:${material}`, answer);
  const reply = await ask(`hawkeye lookup u:${NAME} b:${material} t:10m r:#world #count`, /Matching events: \d+/);
  check(name, reply.endsWith(`Matching events: ${recorded}`), reply);
}

const warnedOfSlowPlacement = () => lines.some(line => line.includes('edits blocks one by one'));
const DONE = /CHAT .*operation completed/i;

async function withdrawals(feet) {
  const barrels = [];
  for (let x = -3; x <= 3; x++) for (let z = -3; z <= 3; z++) barrels.push(feet.offset(x, -1, z));
  run(`fill ${at(barrels[0])} ${at(barrels.at(-1))} minecraft:barrel{Items:[{Slot:0b,id:"minecraft:diamond",count:10}]} replace`);
  run(`clear ${NAME}`);
  await sleep(1500);
  await ask('hawkeye purge t:1s', /Purge done/);
  const diamond = bot.registry.itemsByName.diamond.id;
  for (const barrel of barrels) {
    const window = await bot.openContainer(bot.blockAt(barrel));
    await window.withdraw(diamond, null, 10);
    window.close();
    await sleep(60);
  }
  await sleep(800);
  return barrels;
}

async function diamonds(barrels) {
  const counts = [];
  for (const barrel of barrels) {
    const reply = await ask(`data get block ${at(barrel)} Items`, /has the following block data/);
    counts.push([...reply.matchAll(/count: (\d+)/g)].reduce((sum, match) => sum + Number(match[1]), 0));
  }
  return counts;
}

async function main() {
  try {
    setting('Hawkeye/config.yml', /blocks-per-tick: \d+/, 'blocks-per-tick: 1');
    setting('FastAsyncWorldEdit/config.yml', /^    fast-placement: \w+$/m, '    fast-placement: true');
    setting('FastAsyncWorldEdit/config.yml', /^region-restrictions: \w+$/m, 'region-restrictions: true');
    fs.writeFileSync(path.join(serverDir, 'permissions.yml'), ['worldedit.selection.pos', 'worldedit.region.set',
        'worldedit.anyblock.default-nbt'].map(permission => `${permission}:\n  default: true\n`).join(''));
    await start();
    run('difficulty peaceful');
    await join();
    run(`gamemode survival ${NAME}`);
    await sleep(1500);
    const feet = bot.entity.position.floored();
    await heldBlocks(feet);
    await replacedBarrel(feet);
    await rejoinedChest(feet, 0);
    await rejoinedChest(feet, 2100);
    await openMinecart(feet);
    // An earlier run may have set some of these: setting a block that is already there is no event.
    run(`fill ${at(feet.offset(4, 0, 4))} ${at(feet.offset(7, 3, 7))} minecraft:air`);
    await edit(feet, 'stone', /No allowed region/, 0, 'a player\'s edit that a region refuses is not recorded');
    setting('FastAsyncWorldEdit/config.yml', /^region-restrictions: \w+$/m, 'region-restrictions: false');
    setting('FastAsyncWorldEdit/config.yml', /^    max-blockstates: \d+$/m, '    max-blockstates: 1');
    await ask('fawe reload', /reloaded/i);
    await edit(feet, 'oak_sign', /Too many block entities/, 0, 'a chunk that a limit refuses is not recorded');
    // The box may lie in several chunks, each refused on its own: even the smallest part has more than one sign.
    for (const corner of [feet.offset(4, 0, 4), feet.offset(7, 0, 4), feet.offset(4, 3, 7), feet.offset(7, 3, 7)]) {
      const reply = await ask(`execute if block ${at(corner)} minecraft:oak_sign`, /Test (passed|failed)/);
      check('the refused signs are not there', reply.includes('failed'), at(corner));
    }
    setting('FastAsyncWorldEdit/config.yml', /^    max-blockstates: \d+$/m, '    max-blockstates: 1337');
    await ask('fawe reload', /reloaded/i);
    await edit(feet, 'stone', DONE, 64, 'a player\'s edit of 64 blocks is recorded');
    check('the console has no warning about fast-placement', !warnedOfSlowPlacement());
    const barrels = await withdrawals(feet);
    const before = await diamonds(barrels);
    check('the bot emptied 49 barrels', before.length === 49 && before.every(count => count === 0), before.join(' '));
    const command = `hawkeye rollback u:${NAME} a:-container t:10m r:#world`;
    await ask(command, /Starting the rollback/);
    await sleep(1000);
    bot.quit();
    await stop();

    setting('FastAsyncWorldEdit/config.yml', /^    fast-placement: \w+$/m, '    fast-placement: false');
    await start();
    const halfway = await diamonds(barrels);
    const returned = halfway.filter(count => count === 10).length;
    check('the stop cut the rollback short', returned > 0 && returned < 49, `${returned} of 49 barrels returned`);
    await ask(command, /Finished the rollback/);
    const after = await diamonds(barrels);
    check('every barrel has its 10 diamonds once', after.every(count => count === 10), after.join(' '));
    await join();
    await sleep(1500);
    await edit(feet, 'dirt', DONE, 0, 'without fast-placement a player\'s edit is not recorded');
    check('the console warns about fast-placement', warnedOfSlowPlacement());
    bot.quit();
  } catch (error) {
    check('the script ran to its end', false, error.stack);
  } finally {
    await stop();
    server.kill('SIGKILL');
    originals.forEach((text, target) => fs.writeFileSync(target, text));
    fs.writeFileSync(path.join(serverDir, 'e2e-console.log'), lines.join('\n'));
    const errors = lines.filter(line => /hawkeye/i.test(line) && /ERROR|Exception/.test(line));
    check('Hawkeye logged no error', errors.length === 0, errors.slice(0, 3).join(' / '));
    console.log(failed ? 'RESULT: FAILED' : 'RESULT: PASSED');
    process.exit(failed ? 1 : 0);
  }
}
main();
