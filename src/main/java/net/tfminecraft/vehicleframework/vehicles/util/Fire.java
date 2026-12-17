package net.tfminecraft.vehicleframework.vehicles.util;

public class Fire {
	private int progress;
	
	public Fire() {
		progress = (int) Math.round(Math.random()*7);
		if(progress < 1) progress = 1;
	}
	
	public void setProgress(int a) {
		progress = a;
		if(progress > 100) progress = 100;
		if(progress < 0) progress = 0;
	}
	
	public boolean engulfed() {
		if(progress == 100) return true;
		return false;
	}
	
	public int getProgress() {
		return progress;
	}
	
	public void tick() {
		progress += (int) Math.round(Math.random()*11);
		if(progress > 100) progress = 100;
	}
	
	public void fight() {
		progress -= (int) Math.round(Math.random()*3);
		if(progress < 0) progress = 0;
	}
	
	/** The {@code messages.yml} key that describes the fire. */
	public String getFireKey() {
		if(progress > 70) return "part.fire.massive";
		return progress > 40 ? "part.fire.large" : "part.fire.small";
	}
}
