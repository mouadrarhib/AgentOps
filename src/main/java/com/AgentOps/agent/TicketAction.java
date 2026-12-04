package com.AgentOps.agent;

/** A validated action staged by the tool executor until the assistant reply is saved. */
public record TicketAction(Type type, String arguments) {
    public enum Type { CREATE_TICKET, UPDATE_TICKET }
}
