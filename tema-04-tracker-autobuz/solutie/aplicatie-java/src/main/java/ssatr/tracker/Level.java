package ssatr.tracker;

/**
 * Nivelul de apropiere, calculat de aplicația Java și trimis plăcii.
 * Numele se trimit ca text în mesajul MQTT și trebuie să fie identice cu
 * LEVEL_NAMES din esp32_tracker.ino.
 */
public enum Level {
    /** niciun autobuz pe care îl putem urmări */
    NONE,
    /** autobuzul e departe: mai ai timp */
    FAR,
    /** autobuzul se apropie: pregătește-te */
    SOON,
    /** pleacă acum spre stație, ca să prinzi autobuzul */
    LEAVE,
    /** autobuzul este la stație */
    AT_STOP
}