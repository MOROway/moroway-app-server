package morowayAppTeamplay;

import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import morowayAppTeamplay.scheme.RejoinGameJson;
import morowayAppTeamplay.scheme.RejoinStateJson;
import morowayAppTeamplay.scheme.SetGameJson;

@ServerEndpoint(value = "/moroway-app-java/")
public class Client {

	TimerTask closeTimeoutTask;

	private Game game;

	private final Gson gson = new Gson();

	int id;

	private boolean locomotive = false;

	String name;

	private Session session;

	private void closeSession() {
		closeSession(session);
	}

	private void closeSession(Session session) {
		if (session != null && session.isOpen()) {
			try {
				session.close();
			} catch (Exception e) {
				if (Globals.DEBUG) {
					e.printStackTrace();
				}
			}
		}
	}

	private void destroyGame(Game game) {
		synchronized (Globals.CLIENTS) {
			Globals.CLIENTS.remove(this);
		}
		if (game != null) {
			List<Client> clients;
			// Players closing meanwhile wait for the game to end (see onClose)
			synchronized (game) {
				game.clearTimeouts();
				synchronized (game.clients) {
					clients = game.clients.stream().filter(c -> c != null).toList();
					// Their closing sessions then find no game to wait for
					clients.forEach(c -> c.game = null);
					game.clients.clear();
				}
				// Also players who closed already: their timers, which would remove them, end here
				synchronized (Globals.CLIENTS) {
					Globals.CLIENTS.removeAll(clients);
				}
				synchronized (game.clientsActive) {
					game.clientsActive.clear();
				}
				synchronized (game.clientsSyncing) {
					game.clientsSyncing.clear();
				}
				synchronized (game.clientsPaused) {
					game.clientsPaused.clear();
				}
				synchronized (game.clientsPausedBy) {
					game.clientsPausedBy.clear();
				}
				synchronized (Globals.GAMES) {
					Globals.GAMES.remove(game);
				}
			}
			game = null;
			clients.forEach(c -> {
				closeSession(c.session);
			});
		}
	}

	private String getKeyString(int length) {
		String alphabet = "abcdefghjkmnpqrstuvwxyz"; // without i, l and o to avoid confusion (I/l) and (0/O)
		double valueForNumber = 0.3;
		String key = "";
		for (int i = 0; i < length; i++) {
			double random = Math.random();
			if (random < valueForNumber) {
				key += (int) (random / valueForNumber * 10);
			} else {
				char toAdd = alphabet
						.charAt((int) ((random - valueForNumber) / (1 - valueForNumber) * alphabet.length()));
				if (Math.random() < 0.5) {
					toAdd = Character.toUpperCase(toAdd);
				}
				key += toAdd;
			}
		}
		return key;
	}

	@OnClose
	public void onClose() {
		final Game gameLocal = game;
		if (gameLocal == null) {
			destroyGame(gameLocal);
			return;
		}
		// The game ending meanwhile (destroyGame) and the wait for this player exclude each other
		synchronized (gameLocal) {
			if (game == null) {
				destroyGame(null);
				return;
			}
			if (!gameLocal.running) {
				// Before the start a player may leave the app for a while, e.g. to share the game link,
				// and lose the connection: the game waits for the player to rejoin
				if (Globals.DEBUG) {
					System.out.println("Game left before start by " + id);
				}
				if (gameLocal.closeTimeout == null) {
					gameLocal.closeTimeout = new Timer();
				}
				if (closeTimeoutTask != null) {
					closeTimeoutTask.cancel();
				}
				closeTimeoutTask = new TimerTask() {
					@Override
					public void run() {
						if (Globals.DEBUG) {
							System.out.println("Game permanently left before start by " + id);
						}
						endGame(gameLocal);
					}
				};
				gameLocal.closeTimeout.schedule(closeTimeoutTask, 180000);
				return;
			}
			synchronized (gameLocal.clientsActive) {
				if (gameLocal.clientsActive.size() <= 1) {
					destroyGame(gameLocal);
					return;
				}
			}
			synchronized (gameLocal.clientsPausedBy) {
				if (!gameLocal.clientsPausedBy.contains(this)) {
					gameLocal.clientsPausedBy.add(this);
				}
			}
			if (Globals.DEBUG) {
				System.out.println("Game left by " + id);
			}
			sendToClients(gson.toJson(new MessageOut(null, "pause")));
			if (gameLocal.closeTimeout == null) {
				gameLocal.closeTimeout = new Timer();
			}
			if (closeTimeoutTask != null) {
				closeTimeoutTask.cancel();
			}
			closeTimeoutTask = new TimerTask() {
				@Override
				public void run() {
					if (Globals.DEBUG) {
						System.out.println("Game permanently left by " + id);
					}
					leaveRunningGame(gameLocal);
				}
			};
			gameLocal.closeTimeout.schedule(closeTimeoutTask, 60000);
		}
	}

	@OnError
	public void onError(Throwable t) {
		if (Globals.DEBUG) {
			t.printStackTrace();
		}
		closeSession();
	}

	@OnMessage
	public void onMessage(String message) {
		// Convert JSON-Message to Object
		try {
			MessageIn messageIn = gson.fromJson(message, MessageIn.class);
			if (processMessage(messageIn, game)) {
				return;
			}
			sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
		} catch (JsonParseException e) {
			if (Globals.DEBUG) {
				e.printStackTrace();
			}
			sendToClient(gson.toJson(new MessageOut(this, null, null, Globals.ERROR_LEVEL_ERROR)));
		}
	}

	@OnOpen
	public void onOpen(Session session) {
		this.session = session;
		int newClientId = 0;
		synchronized (Globals.CLIENTS) {
			Collections.sort(Globals.CLIENTS, new Comparator<Client>() {
				@Override
				public int compare(Client c1, Client c2) {
					if (c1 == null) {
						return -1;
					}
					if (c2 == null) {
						return 1;
					}
					return c1.id < c2.id ? -1 : 1;
				}
			});
			Iterator<Client> iterator = Globals.CLIENTS.iterator();
			while (iterator.hasNext()) {
				Client current = iterator.next();
				if (current != null && current.id > newClientId) {
					break;
				} else {
					newClientId++;
				}
			}
			id = newClientId;
			Globals.CLIENTS.add(this);
		}
	}

	private boolean processMessage(MessageIn messageIn, Game game) {
		switch (messageIn.mode) {
		case "hello":
			// Client first calls
			final double version = Double.parseDouble(messageIn.data);
			if (version < Globals.VERSION_MIN) {
				return false;
			}
			final int versionErrorLevel;
			if (version < Globals.VERSION_CURRENT) {
				versionErrorLevel = Globals.ERROR_LEVEL_WARNING;
			} else {
				versionErrorLevel = Globals.ERROR_LEVEL_OKAY;
			}
			sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, versionErrorLevel)));
			return true;
		case "init":
			// Client sends player name
			final String pattern = "[^a-zA-Z0-9]";
			final String messageInName;
			if (messageIn.data == null || messageIn.data.replaceAll(pattern, "").equals("")) {
				messageInName = "anonymous";
			} else {
				messageInName = messageIn.data.replaceAll(pattern, "");
			}
			name = messageInName;
			sendToClient(gson.toJson(new MessageOut(this, messageIn.mode)));
			return true;
		case "connect":
			// Client requests to set up a new game
			locomotive = true;
			final String newGameKey = getKeyString((int) (Math.random() * 3 + 5));
			int newGameId = 0;
			synchronized (Globals.GAMES) {
				Collections.sort(Globals.GAMES, new Comparator<Game>() {
					@Override
					public int compare(Game g1, Game g2) {
						if (g1 == null) {
							return -1;
						}
						if (g2 == null) {
							return 1;
						}
						return g1.id < g2.id ? -1 : 1;
					}
				});
				Iterator<Game> iterator = Globals.GAMES.iterator();
				while (iterator.hasNext()) {
					Game current = iterator.next();
					if (current != null && current.id > newGameId) {
						break;
					} else {
						newGameId++;
					}
				}
				this.game = game = new Game(newGameId, newGameKey, this);
				Globals.GAMES.add(game);
			}
			sendToClient(gson
					.toJson(new MessageOut(this, messageIn.mode, gson.toJson(new SetGameJson(newGameId, newGameKey)))));
			return true;
		case "join":
			// Client requests to join an existing game
			try {
				SetGameJson gameToJoin = gson.fromJson(messageIn.data, SetGameJson.class);
				if (gameToJoin.key == null) {
					return false;
				}
				synchronized (Globals.GAMES) {
					game = Globals.GAMES.stream()
							.filter(g -> g != null && g.id == gameToJoin.id && g.key.equals(gameToJoin.key)).findFirst()
							.orElse(null);
				}
				if (game == null) {
					return false;
				}
				synchronized (game.clients) {
					if (game.clients.size() >= Globals.GAME_MAX_PLAYERS) {
						return false;
					}
				}
				synchronized (game.clientsActive) {
					if (!game.clientsActive.isEmpty()) {
						return false;
					}
				}
				this.game = game;
				final int currentGameSize;
				synchronized (game.clients) {
					game.clients.add(this);
					currentGameSize = game.clients.size();
				}
				sendToClients(gson.toJson(new MessageOut(this, messageIn.mode, Integer.toString(currentGameSize))));
			} catch (JsonParseException e) {
				if (Globals.DEBUG) {
					e.printStackTrace();
				}
				return false;
			}
			return true;
		case "start":
			// Client wants to start the game
			if (game == null) {
				return false;
			}
			synchronized (game.clientsActive) {
				if (game.clientsActive.contains(this)) {
					return false;
				}
				game.clientsActive.add(this);
				if (!startIfReady(game)) {
					sendToClients(gson.toJson(new MessageOut(this, messageIn.mode, "wait")));
				}
			}
			return true;
		case "action":
			// Client triggers an action
			if (game == null) {
				return false;
			}
			synchronized (game.clientsSyncing) {
				if (!game.clientsSyncing.isEmpty()) {
					return false;
				}
			}
			sendToClients(gson.toJson(new MessageOut(this, messageIn.mode, messageIn.data)));
			return true;
		case "sync-request":
			// Client requests to sync
			if (game == null || !locomotive) {
				return false;
			}
			synchronized (game.clientsSyncing) {
				if (!game.clientsSyncing.isEmpty()) {
					return false;
				}
				game.clearSyncTimeout();
				final Game gameLocal = game;
				game.syncTimeout = new Timer();
				game.syncTimeoutTask = new TimerTask() {
					@Override
					public void run() {
						if (gameLocal != null) {
							synchronized (gameLocal.clientsSyncing) {
								gameLocal.clientsSyncing.clear();
							}
							sendToClients(
									gson.toJson(new MessageOut(null, "sync-done", null, Globals.ERROR_LEVEL_WARNING)));
						}
					}
				};
				game.syncTimeout.schedule(game.syncTimeoutTask, 7500);
			}
			sendToClients(gson.toJson(new MessageOut(null, messageIn.mode, messageIn.data)));
			return true;
		case "sync-ready":
			// Client is ready to sync
			if (game == null) {
				return false;
			}
			final int currentGameSizeForSyncReady;
			synchronized (game.clients) {
				currentGameSizeForSyncReady = game.clients.size();
			}
			synchronized (game.clientsSyncing) {
				if (!game.clientsSyncing.contains(this)) {
					game.clientsSyncing.add(this);
				}
				if (game.clientsSyncing.size() == currentGameSizeForSyncReady) {
					sendToClients(gson.toJson(new MessageOut(null, messageIn.mode)));
				}
			}
			return true;
		case "sync-task":
			// Client sends sync task
			if (game == null || !locomotive) {
				return false;
			}
			final int currentGameSizeForSyncTask;
			synchronized (game.clients) {
				currentGameSizeForSyncTask = game.clients.size();
			}
			synchronized (game.clientsSyncing) {
				if (game.clientsSyncing.size() != currentGameSizeForSyncTask) {
					return false;
				}
			}
			sendToClients(gson.toJson(new MessageOut(null, messageIn.mode, messageIn.data)));
			return true;
		case "sync-done":
			// Client finished sync tasks (or sync is cancelled)
			if (game == null) {
				return false;
			}
			synchronized (game.clientsSyncing) {
				game.clientsSyncing.remove(this);
				if (game.clientsSyncing.isEmpty()) {
					game.clearSyncTimeout();
					sendToClients(gson.toJson(new MessageOut(null, messageIn.mode)));
				}
			}
			return true;
		case "pause-request":
			// Client requests to pause
			if (game == null) {
				return false;
			}
			synchronized (game.clientsPausedBy) {
				if (!game.clientsPausedBy.contains(this)) {
					game.clientsPausedBy.add(this);
				}
			}
			sendToClients(gson.toJson(new MessageOut(null, "pause")));
			return true;
		case "pause":
			// Client pauses game
			if (game == null) {
				return false;
			}
			synchronized (game.clientsPaused) {
				if (!game.clientsPaused.contains(this)) {
					game.clientsPaused.add(this);
				}
			}
			return true;
		case "resume-request":
			// Client requests to resume
			if (game == null) {
				return false;
			}
			synchronized (game.clientsPausedBy) {
				game.clientsPausedBy.remove(this);
				if (game.clientsPausedBy.isEmpty()) {
					sendToClients(gson.toJson(new MessageOut(null, "resume")));
				}
			}
			return true;
		case "resume":
			// Client resumes game
			if (game == null) {
				return false;
			}
			synchronized (game.clientsPaused) {
				game.clientsPaused.remove(this);
			}
			return true;
		case "chat-msg":
			// Client sends a chat message
			if (game == null) {
				return false;
			}
			sendToClients(gson.toJson(new MessageOut(this, "chat-msg",
					(messageIn.data.length() > 500) ? messageIn.data.substring(0, 500) : messageIn.data)));
			return true;
		case "leave":
			// Client leaves on purpose: at once instead of after the wait for a rejoin
			if (game == null) {
				return false;
			}
			if (game.running) {
				leaveRunningGame(game);
			} else {
				endGame(game);
			}
			return true;
		case "rejoin":
			// Client requests to rejoin an existing game after connection loss
			try {
				RejoinGameJson rejoinData = gson.fromJson(messageIn.data, RejoinGameJson.class);
				if (rejoinData.sessionName == null) {
					if (Globals.DEBUG) {
						System.out.println("Rejoin failed. Reason: " + 1);
					}
					sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
					closeSession();
					return false;
				}
				if (rejoinData.gameKey == null) {
					if (Globals.DEBUG) {
						System.out.println("Rejoin failed. Reason: " + 2);
					}
					sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
					closeSession();
					return false;
				}
				Client oldClient;
				synchronized (Globals.CLIENTS) {
					oldClient = Globals.CLIENTS.stream().filter(c -> c != null && c.name != null
							&& c.id == rejoinData.sessionId && c.name.equals(rejoinData.sessionName)).findFirst()
							.orElse(null);
				}
				if (oldClient == null) {
					if (Globals.DEBUG) {
						System.out.println("Rejoin failed. Reason: " + 3);
					}
					sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
					closeSession();
					return false;
				}
				synchronized (Globals.GAMES) {
					game = Globals.GAMES.stream()
							.filter(g -> g != null && g.id == rejoinData.gameId && g.key.equals(rejoinData.gameKey))
							.findFirst().orElse(null);
				}
				if (game == null) {
					if (Globals.DEBUG) {
						System.out.println("Rejoin failed. Reason: " + 4);
					}
					sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
					closeSession();
					return false;
				}
				if (!game.clients.contains(oldClient)) {
					if (Globals.DEBUG) {
						System.out.println("Rejoin failed. Reason: " + 6);
					}
					sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
					closeSession();
					return false;
				}
				if (oldClient.closeTimeoutTask != null) {
					oldClient.closeTimeoutTask.cancel();
				}
				oldClient.game = null;
				locomotive = oldClient.locomotive;
				id = oldClient.id;
				name = oldClient.name;
				this.game = game;
				// This client is in the list since it connected
				synchronized (Globals.CLIENTS) {
					Globals.CLIENTS.remove(oldClient);
				}
				synchronized (game.clients) {
					int index = game.clients.indexOf(oldClient);
					if (index >= 0) {
						game.clients.set(index, this);
					}
				}
				synchronized (game.clientsActive) {
					int index = game.clientsActive.indexOf(oldClient);
					if (index >= 0) {
						game.clientsActive.set(index, this);
					}
				}
				synchronized (game.clientsSyncing) {
					int index = game.clientsSyncing.indexOf(oldClient);
					if (index >= 0) {
						game.clientsSyncing.set(index, this);
					}
				}
				synchronized (game.clientsPaused) {
					int index = game.clientsPaused.indexOf(oldClient);
					if (index >= 0) {
						game.clientsPaused.set(index, this);
					}
				}
				synchronized (game.clientsPausedBy) {
					if (game.clientsPausedBy.contains(oldClient)) {
						game.clientsPausedBy.remove(oldClient);
						if (game.clientsPausedBy.isEmpty()) {
							sendToClients(gson.toJson(new MessageOut(null, "resume")));
						}
					}
				}
				// Before the start the player may have missed how the team changed meanwhile
				final int teamSize;
				synchronized (game.clients) {
					teamSize = game.clients.size();
				}
				final int readySize;
				final boolean ready;
				synchronized (game.clientsActive) {
					readySize = game.clientsActive.size();
					ready = game.clientsActive.contains(this);
				}
				sendToClient(gson.toJson(new MessageOut(this, messageIn.mode,
						gson.toJson(new RejoinStateJson(teamSize, readySize, ready, game.running)))));
				startIfReady(game);
			} catch (JsonParseException e) {
				if (Globals.DEBUG) {
					e.printStackTrace();
				}
				if (Globals.DEBUG) {
					System.out.println("Rejoin failed. Reason: " + 100);
				}
				sendToClient(gson.toJson(new MessageOut(this, messageIn.mode, null, Globals.ERROR_LEVEL_ERROR)));
				closeSession();
				return false;
			}
			if (Globals.DEBUG) {
				System.out.println("Rejoin by " + id);
			}
			return true;
		}
		return false;
	}

	// Ends the game as the player leaves: the others learn who left, so they do not rejoin
	private void endGame(Game game) {
		final String message = gson.toJson(new MessageOut(this, "leave", null, Globals.ERROR_LEVEL_ERROR));
		synchronized (game.clients) {
			game.clients.stream().filter(c -> c != this).forEach(c -> sendToClient(c, message));
		}
		destroyGame(game);
	}

	// Removes the player from the running game for good: the others go on without the player,
	// unless the player provided the trains (locomotive) or only one teammate would be left
	private void leaveRunningGame(Game game) {
		if (locomotive || game.clientsActive.size() <= 2) {
			endGame(game);
			return;
		}
		synchronized (Globals.CLIENTS) {
			Globals.CLIENTS.remove(this);
		}
		synchronized (game.clients) {
			game.clients.remove(this);
		}
		synchronized (game.clientsActive) {
			game.clientsActive.remove(this);
		}
		synchronized (game.clientsSyncing) {
			game.clientsSyncing.remove(this);
		}
		synchronized (game.clientsPaused) {
			game.clientsPaused.remove(this);
		}
		synchronized (game.clientsPausedBy) {
			if (game.clientsPausedBy.contains(this)) {
				game.clientsPausedBy.remove(this);
				if (game.clientsPausedBy.isEmpty()) {
					sendToClients(gson.toJson(new MessageOut(null, "resume")));
				}
			}
		}
		sendToClients(gson.toJson(new MessageOut(this, "leave", null, Globals.ERROR_LEVEL_WARNING)));
		// The session closing afterwards finds no game to wait for
		this.game = null;
	}

	// Starts the game once all players are ready and connected, so a player who lost the
	// connection before gets it started on rejoining; returns whether it started
	private boolean startIfReady(Game game) {
		synchronized (game.clientsActive) {
			synchronized (game.clients) {
				if (game.running || game.clientsActive.size() != game.clients.size()
						|| !game.clients.stream().allMatch(c -> c.session != null && c.session.isOpen())) {
					return false;
				}
			}
			game.running = true;
		}
		sendToClients(gson.toJson(new MessageOut(this, "start", "run")));
		return true;
	}

	private void sendToClient(Client client, String message) {
		if (client == null) {
			return;
		}
		Session session = client.session;
		if (session != null && session.isOpen()) {
			try {
				session.getBasicRemote().sendText(message);
			} catch (Exception e) {
				if (Globals.DEBUG) {
					e.printStackTrace();
				}
			}
		}
	}

	private void sendToClient(String message) {
		sendToClient(this, message);
	}

	private void sendToClients(String message) {
		final Game gamelocal = game;
		if (gamelocal != null) {
			synchronized (gamelocal.clients) {
				gamelocal.clients.stream().forEach(c -> {
					sendToClient(c, message);
				});
			}
		}
	}

}
