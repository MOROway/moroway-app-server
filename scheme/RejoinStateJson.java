package morowayAppTeamplay.scheme;

public class RejoinStateJson {

	public final int teamSize;
	public final int readySize;
	public final boolean ready;
	public final boolean running;

	public RejoinStateJson(int teamSize, int readySize, boolean ready, boolean running) {
		this.teamSize = teamSize;
		this.readySize = readySize;
		this.ready = ready;
		this.running = running;
	}

}
