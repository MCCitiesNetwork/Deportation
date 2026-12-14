import { test, expect } from '@plugwright/runner';
import { configure, deport, readConfig, reload, restoreAfter, say, staff, text, writeConfig } from '../support/deportation.js';

test('reload: a message change applies and the file keeps its comments', async ctx => {
    const admin = await staff(ctx);
    await configure(ctx, admin, { 'player-not-deported': 'reworded <player>' }, 'language.yml');
    await say(admin, `/undeport ${ctx.player.username}`);
    await expect(admin).toHaveReceivedMessage(`reworded ${ctx.player.username}`);
    expect(readConfig(ctx.server, 'language.yml')).toContain('# Deportation Plugin Language File');
});

for (const name of ['config.yml', 'language.yml']) {
    test(`reload: a broken ${name} changes nothing`, async ctx => {
        const { server, player } = ctx;
        const admin = await staff(ctx);
        restoreAfter(ctx, admin, 'config.yml', 'language.yml');
        // The other file holds a valid change, which must not be applied on its own.
        writeConfig(server, 'language.yml', 'player-not-deported: "half applied"\n');
        writeConfig(server, name, 'key: [unclosed\n');
        await say(admin, '/deportation reload');
        await expect(admin).toHaveReceivedMessage(text('reload-failed'));
        await say(admin, `/undeport ${player.username}`);
        await expect(admin).toHaveReceivedMessage(text('player-not-deported', { player: player.username }));
        expect(readConfig(server, name)).toBe('key: [unclosed\n');
    });
}

test('reload: an incomplete language file falls back to the shipped text', async ctx => {
    const { server, player } = ctx;
    const admin = await staff(ctx);
    restoreAfter(ctx, admin, 'language.yml');
    writeConfig(server, 'language.yml', 'prefix-of-mine: "x"\n');
    await reload(admin);
    await deport(admin, player.username);
    expect(readConfig(server, 'language.yml')).toBe('prefix-of-mine: "x"\n');
});
