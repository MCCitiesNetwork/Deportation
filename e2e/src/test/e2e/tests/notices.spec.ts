import { test, expect, sleep, waitUntil } from '@plugwright/runner';
import {
    GROUND, WORLD, actionBars, configure, deport, historyLine, neverReceives, probe, say, sees, staff, state, text, undeport,
} from '../support/deportation.js';

test('action bar: counts down for the deported player and stops on release', async ctx => {
    const { player } = ctx;
    const mod = await staff(ctx);
    const bars = actionBars(player);
    const line = text('deportation-actionbar', { reason: 'the reason', time: /\d+m \d+s/ });
    await deport(mod, player.username, { reason: 'the reason', time: '1h' });
    await waitUntil(() => new Set(bars.filter(bar => line.test(bar))).size >= 2, { timeout: 8000 });
    await undeport(mod, player.username);
    const count = bars.length;
    await sleep(2500);
    expect(bars.length).toBe(count);
});

test('reminder: a reloaded period takes effect, for deported players only', async ctx => {
    const { player } = ctx;
    const mod = await staff(ctx);
    await deport(mod, player.username);
    await configure(ctx, mod, { 'reminder-ticks': 20 });
    player.clearMessages();
    mod.clearMessages();
    await waitUntil(() => player.messageBuffer.slice().filter(m => m.includes(text('reminder-message'))).length >= 2, { timeout: 8000 });
    await neverReceives(mod, text('reminder-message'), 0);
});

test('visibility: somebody who joins later does not see a deported player', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const before = await ctx.createPlayer();
    await deport(mod, player.username);
    const after = await ctx.createPlayer();
    for (const viewer of [before, after]) {
        expect(await sees(server, viewer, player)).toBe(false);
        expect(viewer.bot.players[player.username]).toBe(undefined);
    }
    expect(await sees(server, player, before)).toBe(true);
    await undeport(mod, player.username);
    for (const viewer of [before, after]) {
        expect(await sees(server, viewer, player)).toBe(true);
    }
});

test('join location: a deported player is sent there, still hidden, and nobody else is', { timeout: 60000 }, async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const free = await ctx.createPlayer();
    await probe(server, 'world', WORLD);
    await configure(ctx, mod, {
        'deport-join-location': { enabled: true, world: WORLD, x: 40.5, y: GROUND, z: 8.5, yaw: 90, pitch: 10 },
    });
    await deport(mod, player.username);
    await player.rejoin();
    await expect.poll(async () => (await state(server, player)).world, { timeout: 10000 }).toBe(WORLD);
    const now = await state(server, player);
    expect([now.x, now.z, now.yaw, now.pitch]).toEqual([40.5, 8.5, 90, 10]);
    expect(await sees(server, mod, player)).toBe(false);
    await free.rejoin();
    expect((await state(server, free)).world).toBe('world');
});

test('join location: an unloaded world leaves the player where they were', { timeout: 60000 }, async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await configure(ctx, mod, { 'deport-join-location': { enabled: true, world: 'no_such_world', x: 0, y: 0, z: 0 } });
    await deport(mod, player.username);
    await player.rejoin();
    await sleep(1000);
    expect((await state(server, player)).world).toBe('world');
});

test('expiry: an online player is released within seconds', { timeout: 60000 }, async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await deport(mod, player.username, { time: '2s' });
    await expect(player).toHaveReceivedMessage(text('deportation-expired'), { timeout: 15000 });
    expect(await sees(server, mod, player)).toBe(true);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(
        historyLine(text('history-event-expire'), text('history-operator-console'), 'griefing'));
});
