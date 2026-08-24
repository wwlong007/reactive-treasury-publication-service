package com.acme.treasury.domain;

public final class DomainConflict extends RuntimeException {
  public DomainConflict(String message) {
    super(message);
  }
}
