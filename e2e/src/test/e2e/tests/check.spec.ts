import { test, expect } from '@plugwright/runner';
import {
    ELSEWHERE, NOTICED, PERMANENT, amend, configure, deport, deportedFor, deportElsewhere, historyLine, leave, mutes,
    neverReceives, probe, say, staff, text, undeport, uuidOf,
} from '../support/deportation.js';

for (const command of ['checkdeport', 'deportcheck', 'deportstatus']) {
    test(`check: /${command} reports a deportation`, async ctx => {
        const { player, server } = ctx;
        const mod = await staff(ctx);
        await deport(mod, player.username, { reason: 'x y', time: '2h' });
        const [mute] = await mutes(server, await uuidOf(server, player));
        await say(mod, `/${command} ${player.username}`);
        await expect(mod).toHaveReceivedMessage(text('check-deportation-status', {
            player: player.username, reason: 'x y', remaining: /1h 59m \d+s/, id: String(mute.id),
        }));
    });
}

test('check: somebody free, and somebody unknown', async ctx => {
    const mod = await staff(ctx);
    await say(mod, `/checkdeport ${ctx.player.username}`);
    await expect(mod).toHaveReceivedMessage(text('check-not-deported', { player: ctx.player.username }));
    await neverReceives(mod, text('history-header'));
    await say(mod, '/checkdeport NeverSeen_3');
    await expect(mod).toHaveReceivedMessage(text('player-not-found', { player: 'NeverSeen_3' }), { timeout: 10000 });
});

test('check: every fragment can be shown', { timeout: 60000 }, async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await configure(ctx, mod, { 'check-deportation-status': 'S=<status> E=<expires> R=<remaining> I=<id>' }, 'language.yml');
    await deport(mod, player.username);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(`S=${text('status-online')} E=${PERMANENT} R=${PERMANENT} I=`);

    await amend(mod, player.username, { time: '1d' });
    await leave(server, player);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(new RegExp(
        `S=${text('status-offline')} E=\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d UTC R=23h 59m`));
});

test('check: history names each event, its operator and its reason, newest first', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await server.execute(`deport ${player.username} --reason one`);
    await expect(player).toHaveReceivedMessage(deportedFor('one'));
    await amend(mod, player.username, { reason: 'two' });
    await undeport(mod, player.username);

    await say(mod, `/checkdeport ${player.username}`);

    await expect(mod).toHaveReceivedMessage(text('check-not-deported', { player: player.username }));
    await expect(mod).toHaveReceivedMessage(text('history-header'));
    const oldest = historyLine(text('history-event-deport'), text('history-operator-console'), 'one');
    await expect(mod).toHaveReceivedMessage(oldest);
    const lines = mod.messageBuffer.slice().filter(line => line.startsWith('• '));
    expect(lines).toHaveLength(3);
    for (const line of lines) {
        const [, when] = /\((.*) UTC\)/.exec(line)!;
        expect(Math.abs(Date.parse(`${when.replace(' ', 'T')}Z`) - Date.now())).toBeLessThan(60_000);
    }
    expect(lines[0]).toMatch(historyLine(text('history-event-undeport'), mod.username, 'two'));
    expect(lines[1]).toMatch(historyLine(text('history-event-amend'), mod.username, 'two'));
    expect(lines[2]).toMatch(oldest);
});

test('check: at most five events are shown, and an offline operator by uuid', { timeout: 60000 }, async ctx => {
    const { player, server } = ctx;
    const [mod, other] = [await staff(ctx), await staff(ctx)];
    const otherUuid = await uuidOf(server, other);
    await deport(other, player.username, { reason: 'r1' });
    for (let n = 2; n <= 6; n++) await amend(other, player.username, { reason: `r${n}` });
    await leave(server, other);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(historyLine(text('history-event-amend'), otherUuid, 'r2'));
    // Every bot shares an address, so lines for linked accounts can appear too; only history has " by ".
    expect(mod.messageBuffer.slice().filter(line => /^• \w+ by /.test(line))).toHaveLength(5);
});

test('check: a deported account on the same address is listed', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const alt = await ctx.createPlayer();
    expect(await probe(server, 'address', alt.username)).toBe(await probe(server, 'address', player.username));
    await deport(mod, alt.username, { reason: 'the alt' });
    await deport(mod, player.username, { reason: 'the main' });

    await say(mod, `/checkdeport ${player.username}`);

    await expect(mod).toHaveReceivedMessage(text('alts-deported-header'), { timeout: 10000 });
    await expect(mod).toHaveReceivedMessage(text('alts-deported-line', { name: alt.username, reason: 'the alt' }));
    await neverReceives(mod, text('alts-deported-line', { name: player.username, reason: 'the main' }), 0);
    await undeport(mod, alt.username);
});

test('check: a deportation without a mute says so', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await deportElsewhere(ctx, await uuidOf(server, player), player.username);
    await expect(player).toHaveReceivedMessage(deportedFor(ELSEWHERE), NOTICED);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(text('check-deportation-status', {
        player: player.username, reason: ELSEWHERE, remaining: PERMANENT, id: text('id-unavailable'),
    }));
});
