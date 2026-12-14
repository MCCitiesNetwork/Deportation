// Gives every bot a name that no earlier one had. Plugwright's own names are four random characters, and the two
// hundred bots of a run sometimes share one; the later test then starts with a player who is already deported.
import { AccountPool, definePlugin, type Account } from '@plugwright/runner';

class NewPlayers extends AccountPool {
    private count = 0;

    override capacity(): number {
        return Infinity;
    }

    override async lease(): Promise<Account> {
        return { username: `pw_${String(++this.count).padStart(4, '0')}`, auth: 'offline' };
    }

    override release(): void {
        // A name is never used again.
    }
}

export default definePlugin({
    name: 'new-players',
    setup({ env }) {
        const players = new NewPlayers(undefined);
        env.accounts = () => players;
    },
});
