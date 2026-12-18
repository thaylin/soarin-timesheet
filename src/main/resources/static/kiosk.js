/*
 * Kiosk page behaviour.
 *
 * How it works:
 *   1. The ID input is kept focused at all times, so a barcode scan (which behaves like
 *      typing the ID and pressing Enter) always lands in it - even if someone clicked
 *      elsewhere on the screen.
 *   2. On Enter, the ID is sent to POST /api/kiosk/scan as JSON, and the input is cleared
 *      immediately (so the ID isn't left on screen).
 *   3. The result is shown in large text with a colour, then after RESET_AFTER_MS the
 *      screen returns to "Ready" for the next person. A new scan replaces the current
 *      result straight away - nobody has to wait.
 *   4. While a result is showing, a small line counts down until that person's next scan will
 *      count ("Your next scan counts in 45 seconds."). The server ignores repeat scans of the
 *      same badge for 60 seconds, and students wanted to know how long to wait (issue #40).
 *      The server sends the number of seconds (nextScanInSeconds); we count down from that
 *      with this computer's timer, so it doesn't matter if the kiosk's clock is a bit off.
 *
 * Safety notes for maintainers:
 *   - Always use textContent (never innerHTML) to put server data on the page. That way a
 *     name containing "<script>" is shown as text instead of being run as code.
 *   - Don't put the student ID (or a typed name) in the URL, local storage, or console.log -
 *     it's a FERPA education record identifier.
 *   - Never add autocomplete/suggestions for names: the kiosk must not reveal who is on the team.
 */
(function () {
    'use strict';

    /** How long a result stays on screen before resetting, in milliseconds. */
    const RESET_AFTER_MS = 5000;

    /** ...and when it includes an admin's notice, which takes longer to read. */
    const RESET_AFTER_NOTICE_MS = 12000;

    /** Headline text for each status returned by the API (see ScanOutcome.java). */
    const HEADLINES = {
        SIGNED_IN: 'Signed IN',
        SIGNED_OUT: 'Signed OUT',
        ALREADY_SIGNED_IN: 'Already signed in',
        ALREADY_SIGNED_OUT: 'Already signed out',
        UNKNOWN_ID: 'Not recognized',
        UNKNOWN_NAME: 'Not recognized',
        NAME_ENTRY_OFF: 'Use your badge',
        ERROR: 'Try again'
    };

    const form = document.getElementById('scan-form');
    const input = document.getElementById('student-id');
    const panel = document.getElementById('result');
    const headline = document.getElementById('result-headline');
    const nameLine = document.getElementById('result-name');
    const hoursLine = document.getElementById('result-hours');
    const messageLine = document.getElementById('result-message');
    const seasonLine = document.getElementById('result-season');
    const noticeLine = document.getElementById('result-notice');
    const nextLine = document.getElementById('result-next');

    let resetTimer = null;

    /** Ticks once a second to update the "next scan counts in..." line; null when not running. */
    let countdownTimer = null;

    // ---- Keep the input focused --------------------------------------------------------

    function keepFocus() {
        if (document.activeElement !== input) {
            input.focus();
        }
    }

    window.addEventListener('load', keepFocus);
    document.addEventListener('click', keepFocus);
    // When the input loses focus, take it back on the next tick.
    input.addEventListener('blur', () => setTimeout(keepFocus, 0));
    // Belt and braces: re-check once a second (e.g. after the window regains focus).
    setInterval(keepFocus, 1000);

    // ---- Display -----------------------------------------------------------------------

    /** Shows a result. `data` has the shape of KioskController.ScanResponse. */
    function show(data) {
        const status = HEADLINES[data.status] ? data.status : 'ERROR';
        panel.dataset.status = status;
        headline.textContent = HEADLINES[status];
        nameLine.textContent = data.displayName || '';
        hoursLine.textContent = data.todayHours ? 'Today: ' + data.todayHours : '';
        seasonLine.textContent = seasonText(data.season);
        messageLine.textContent = data.message || '';
        // The admin's notice (sign-in only). textContent, so it can never run as code.
        noticeLine.textContent = data.notice || '';
        startCountdown(data.nextScanInSeconds);

        clearTimeout(resetTimer);
        resetTimer = setTimeout(showIdle, data.notice ? RESET_AFTER_NOTICE_MS : RESET_AFTER_MS);
    }

    /**
     * The season-progress line, e.g. "2026–27 Season: 34h 00m of 60h 00m – 26h 00m to go".
     * `season` is null unless an admin turned this on (Admin > Settings) and the student has a
     * requirement - then nothing is shown.
     */
    function seasonText(season) {
        if (!season) {
            return '';
        }
        if (season.met) {
            // No emoji here (there used to be a party popper): the Pi's browser has no colour-emoji
            // font and draws them as black boxes (GitHub issue #41).
            return season.name + ': requirement met! (' + season.done + ')';
        }
        return season.name + ': ' + season.done + ' of ' + season.required + ' – ' + season.remaining + ' to go';
    }

    // ---- "Your next scan counts in..." (issue #40) ---------------------------------------

    /**
     * Starts (or restarts) the countdown line. `seconds` is ScanResponse.nextScanInSeconds:
     * a whole number, or null/undefined when there's nothing to count (unknown badge, errors) -
     * then the line is simply left empty.
     */
    function startCountdown(seconds) {
        stopCountdown();
        if (typeof seconds !== 'number' || seconds < 0) {
            return;
        }
        // performance.now() is a stopwatch that can't jump when the computer's clock is changed.
        const deadline = performance.now() + seconds * 1000;
        const tick = () => {
            const left = Math.ceil((deadline - performance.now()) / 1000);
            nextLine.textContent = nextScanText(left);
        };
        tick();
        countdownTimer = setInterval(tick, 1000);
    }

    /** Stops the countdown and clears its line. */
    function stopCountdown() {
        clearInterval(countdownTimer);
        countdownTimer = null;
        nextLine.textContent = '';
    }

    /**
     * The words for the countdown line. Seconds for anything up to two minutes (the normal
     * 60-second window); if an admin configured a longer window (soarin.duplicate-window), round
     * up to minutes so it doesn't read like a stopwatch.
     */
    function nextScanText(secondsLeft) {
        if (secondsLeft <= 0) {
            return 'You can scan again now.';
        }
        if (secondsLeft <= 120) {
            return 'Your next scan counts in ' + secondsLeft + (secondsLeft === 1 ? ' second.' : ' seconds.');
        }
        return 'Your next scan counts in about ' + Math.ceil(secondsLeft / 60) + ' minutes.';
    }

    /** Returns the screen to its waiting state. */
    function showIdle() {
        stopCountdown();
        panel.dataset.status = 'IDLE';
        headline.textContent = 'Ready';
        nameLine.textContent = '';
        hoursLine.textContent = '';
        seasonLine.textContent = '';
        noticeLine.textContent = '';
        messageLine.textContent = 'Scan your badge to sign in or out.';
    }

    // ---- Scanning ----------------------------------------------------------------------

    /**
     * Number of the most recent scan sent to the server. Each scan takes the next number.
     *
     * Why: when two students scan quickly one after the other, both requests are in flight at
     * once and the responses can arrive in either order. If the first student's (slower)
     * response arrived last, it would overwrite the second student's confirmation with the
     * wrong name. So when a response arrives we only display it if it belongs to the newest
     * scan; older responses are ignored (their scans were still recorded by the server).
     */
    let latestScanNumber = 0;

    async function submitScan(studentId) {
        const scanNumber = ++latestScanNumber;
        const isStale = () => scanNumber !== latestScanNumber;
        try {
            const response = await fetch('api/kiosk/scan', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
                body: JSON.stringify({ studentId: studentId }),
                cache: 'no-store'
            });
            // Error responses from our API are JSON too; anything else becomes a generic error.
            let data;
            try {
                data = await response.json();
            } catch (parseError) {
                data = { status: 'ERROR', message: 'Please scan again.' };
            }
            if (isStale()) {
                return; // a newer scan has started; don't overwrite its result
            }
            show(data);
        } catch (networkError) {
            if (isStale()) {
                return;
            }
            show({ status: 'ERROR', message: 'Cannot reach the server. Please tell a mentor.' });
        }
    }

    form.addEventListener('submit', (event) => {
        event.preventDefault(); // stop the browser doing a normal page-reloading form submit
        const studentId = input.value.trim();
        input.value = '';       // clear right away so the ID isn't left on screen
        keepFocus();
        if (studentId) {
            submitScan(studentId);
        }
    });
})();
