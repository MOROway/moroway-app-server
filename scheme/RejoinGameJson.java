package morowayAppTeamplay.scheme;

public class RejoinGameJson {

	public final int sessionId;
	public final String sessionName;
	public final int gameId;
	public final String gameKey;

	public RejoinGameJson(int sessionId, String sessionName, int gameId, String gameKey) {
		this.sessionId = sessionId;
		this.sessionName = sessionName;
		this.gameId = gameId;
		this.gameKey = gameKey;
	}

}
