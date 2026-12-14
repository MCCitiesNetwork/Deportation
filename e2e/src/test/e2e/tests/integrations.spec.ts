import { test, expect } from '@plugwright/runner';
import { activeMutes, amend, configure, deport, groups, mutes, probe, staff, text, undeport, uuidOf } from '../support/deportation.js';

const warning = (message: string): string => text('deport-warning', { message });

test('mutes: one that staff issued is ended, reported, and not restored', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const uuid = await uuidOf(server, player);
    await server.execute(`libertybans mute ${player.username} spamming`);
    await expect.poll(() => activeMutes(server, uuid), { timeout: 10000 }).toHaveLength(1);
    const [old] = await activeMutes(server, uuid);

    await deport(mod, player.username);

    await expect(mod).toHaveReceivedMessage(warning(text('deport-warning-mutes-ended', { ids: `#${old.id}` })));
    const ended = (await mutes(server, uuid)).find(mute => mute.id === old.id)!;
    expect(ended.active).toBe(false);
    expect(ended.reason).toBe('spamming');
    await undeport(mod, player.username);
    expect(await activeMutes(server, uuid)).toHaveLength(0);
});

test('mutes: one undone elsewhere is replaced when the deportation is amended', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const uuid = await uuidOf(server, player);
    await deport(mod, player.username);
    await probe(server, 'undo', (await mutes(server, uuid))[0].id);

    await amend(mod, player.username, { reason: 'again' });

    const active = await activeMutes(server, uuid);
    expect(active).toHaveLength(1);
    expect(active[0].reason).toContain('Deportation: again');
    await undeport(mod, player.username);
    expect(await activeMutes(server, uuid)).toHaveLength(0);
});

test('groups: one that does not exist is named in a warning', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    await configure(ctx, mod, { 'deportation-group': 'no_such_group' });
    await deport(mod, player.username);
    await expect(mod).toHaveReceivedMessage(warning(text('deport-warning-group-missing', { group: 'no_such_group' })));
    expect(await groups(server, await uuidOf(server, player))).not.toContain('no_such_group');
});

test('groups: a player follows the configured group, and leaves the one they were put in', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const uuid = await uuidOf(server, player);
    await server.execute('lp creategroup e2e_jail');
    await server.execute('lp creategroup e2e_prison');
    await deport(mod, player.username);

    await configure(ctx, mod, { 'deportation-group': 'e2e_jail' });
    await amend(mod, player.username);
    expect(await groups(server, uuid)).toContain('e2e_jail');
    expect(await groups(server, uuid)).not.toContain('deported');

    await configure(ctx, mod, { 'deportation-group': 'e2e_prison' });
    await undeport(mod, player.username);
    expect(await groups(server, uuid)).not.toContain('e2e_jail');
});
