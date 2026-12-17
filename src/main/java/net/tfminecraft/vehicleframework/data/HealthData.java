package net.tfminecraft.vehicleframework.data;

public class HealthData {
	private double health;
	private double damage;
	
	private int repairTime;
	private int activeRepairTime;
	
	public HealthData(double h, double d, int r) {
		health = h;
		repairTime = r;
		activeRepairTime = -1;
		damage = d;
	}
	
	public void tick() {
		if(isUnderRepair()) {
			activeRepairTime--;
			if(activeRepairTime == 0) {
				activeRepairTime = -1;
				repair();
			}
		}
	}

	public void setDamage(double d) {
		damage = d;
		if(damage > health) damage = health;
	}
	
	public double getHealth() {
		return health;
	}

	public double getDamage() {
		return damage;
	}
	
	public void damage(double a) {
		damage += a;
		if(damage > health) damage = health;
	}
	
	public void startRepair() {
		activeRepairTime = repairTime;
	}
	public void stopRepair() {
		activeRepairTime = -1;
	}
	private void repair() {
		int a = (int) Math.round(Math.random()*7)+7;
		damage -= a;
		if(damage < 0) damage = 0;
	}
	
	public int getBaseRepairTime() {
		return repairTime;
	}
	public int getRepairTime() {
		return activeRepairTime;
	}
	public boolean isUnderRepair() {
		return activeRepairTime != -1;
	}
	public String getRepairString() {
		double a = Math.round((activeRepairTime/20.0)*10.0)/10.0;
		return a+"s";
	}
	
	public int getHealthPercentage() {
		return percentage(damage, health);
	}

	/** Remaining health as a whole percentage, the way vehicles read it. */
	public static int percentage(double damage, double health) {
		return (int) Math.round((1-damage/health)*100);
	}
	
	/** The {@code messages.yml} key that describes the remaining health. */
	public String getHealthKey() {
		int a = getHealthPercentage();
		if(a > 80) return "part.health.best";
		if(a > 60) return "part.health.good";
		if(a > 40) return "part.health.worn";
		if(a > 20) return "part.health.poor";
		return "part.health.critical";
	}
}
