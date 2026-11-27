package morowayAppTeamplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

class Game {
	final List<Client> clients = Collections.synchronizedList(new ArrayList<>());
	final List<Client> clientsActive = Collections.synchronizedList(new ArrayList<>());
	final List<Client> clientsPaused = Collections.synchronizedList(new ArrayList<>());
	final List<Client> clientsPausedBy = Collections.synchronizedList(new ArrayList<>());
	final List<Client> clientsSyncing = Collections.synchronizedList(new ArrayList<>());

	final int id;
	final String key;

	// Set when the game starts: before, players may lose their connection for longer
	boolean running = false;

	Timer closeTimeout = new Timer();

	Timer syncTimeout = new Timer();
	TimerTask syncTimeoutTask;
	
	Game(int gameId, String gameKey, Client client) {
		id = gameId;
		key = gameKey;
		clients.add(client);
	}

	void clearCloseTimeouts() {
		synchronized (clients) {
			clients.forEach(c -> {
				if (c.closeTimeoutTask != null) {
					c.closeTimeoutTask.cancel();
				}
			});
		}
		
		if (closeTimeout != null) {
			closeTimeout.cancel();
			closeTimeout.purge();
		}
	}

	void clearSyncTimeout() {
		if (syncTimeoutTask != null) {
			syncTimeoutTask.cancel();
		}
		if (syncTimeout != null) {
			syncTimeout.cancel();
			syncTimeout.purge();
		}
	}

	void clearTimeouts() {
		clearCloseTimeouts();
		clearSyncTimeout();
	}

}
