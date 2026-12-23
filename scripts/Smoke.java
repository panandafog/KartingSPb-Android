package com.panandafog.karting;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;

class Smoke {
    public static void main(String[] args) throws Exception {
        byte[] history = Files.readAllBytes(Path.of(args[0]));
        byte[] race = Files.readAllBytes(Path.of(args[1]));
        long id = Long.parseLong(args[2]);
        String days = new String(NativeArchive.parse(history, 0, "drive", 0, true), StandardCharsets.UTF_8);
        if (!days.contains("\"id\":" + id)) throw new AssertionError("Missing race");
        String results = new String(NativeArchive.parse(race, id, "drive", 0, true), StandardCharsets.UTF_8);
        if (!results.contains("\"best\":") || !results.contains("\"pace\":true") ||
            !results.contains("\"average\":")) throw new AssertionError("Missing lap data");
        for (long mode : new long[]{0, id}) {
            if (NativeArchive.parse("invalid".getBytes(), mode, "drive", 0, true) != null) throw new AssertionError("Malformed HTML");
        }
        System.out.printf("Races %d, drivers %d, timed laps %d%n",
            days.split("\"id\":").length-1, results.split("\"laps\":").length-1, results.split("\"time\":").length-1);
    }
}
