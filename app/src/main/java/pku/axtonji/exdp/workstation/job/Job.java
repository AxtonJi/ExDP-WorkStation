package pku.axtonji.exdp.workstation.job;

public interface Job {
  void start() throws YieldException;
}
