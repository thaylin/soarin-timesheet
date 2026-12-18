/*
 * Admin idle sign-out (GitHub issue #39).
 *
 * After a few minutes (soarin.admin-idle-timeout, 5 by default) with no mouse, keyboard, scroll or
 * touch activity, the admin page opens the kiosk. Opening the kiosk page signs you out
 * (KioskVisitSignOutFilter.java), so a shared shop computer is never left signed in. Shortly before
 * that, a "Still there?" banner counts down; any activity (or its button) cancels it.
 *
 * Loaded on every admin page by the "head" fragment in templates/admin/fragments.html, which also
 * provides the settings in <meta name="soarin-admin-idle-..."> tags. The whole design (and why the
 * server's own session timeout is a little longer than this one) is explained in
 * AdminIdleTimeout.java.
 *
 * Details worth knowing before changing this file:
 *   - Several admin tabs share one idle clock. Each tab writes the time of its latest activity to
 *     localStorage (just a number - no personal data), and every tab uses the newest one. Without
 *     this, a forgotten background tab would sign you out while you work in another tab.
 *   - Typing into a long form never talks to the server, so while you're active we call
 *     GET /admin/keep-alive at most once a minute (AdminKeepAliveController) to stop the server
 *     timing out your sign-in underneath you.
 *   - Times use Date.now() (the wall clock), not timers alone: browsers pause timers while a laptop
 *     sleeps, and on waking we want to notice that the time is already up.
 *   - No innerHTML anywhere: the banner is built with createElement/textContent.
 */
(function () {
    'use strict';

    /** Reads <meta name="soarin-admin-idle-NAME" content="..."> (see fragments.html); null if absent. */
    function setting(name) {
        const tag = document.querySelector('meta[name="soarin-admin-idle-' + name + '"]');
        return tag ? tag.getAttribute('content') : null;
    }

    const IDLE_MS = Number(setting('seconds')) * 1000;
    const WARNING_MS = Number(setting('warning-seconds')) * 1000;
    const KEEP_ALIVE_MS = Number(setting('keep-alive-seconds')) * 1000;
    const SIGNED_IN = setting('signed-in') === 'true'; // tag only present when signed in
    const KEEP_ALIVE_URL = setting('keep-alive-url');
    const KIOSK_URL = setting('kiosk-url');
    if (!(IDLE_MS > 0) || !KIOSK_URL) {
        return;
    }

    /** localStorage key shared by all admin tabs. Holds a timestamp (milliseconds), nothing else. */
    const STORAGE_KEY = 'soarin-admin-last-activity';

    /** Mouse movement fires dozens of times a second; one activity note per second is plenty. */
    const ACTIVITY_THROTTLE_MS = 1000;

    let lastActivity = Date.now();   // loading this page counts as activity
    let lastPing = Date.now();       // ...and loading it reached the server, like a ping
    let leaving = false;             // true once we've started opening the kiosk

    // ---- Activity -------------------------------------------------------------------------

    /** The newest activity time from any admin tab (ignoring nonsense such as future times). */
    function newestActivity() {
        let shared = 0;
        try {
            shared = Number(window.localStorage.getItem(STORAGE_KEY)) || 0;
        } catch (e) {
            // localStorage can be switched off (private mode, strict settings); just use this tab.
        }
        return shared > lastActivity && shared <= Date.now() ? shared : lastActivity;
    }

    /**
     * Records activity (mouse, keys...). `force` skips the one-second throttle (the banner's button).
     *
     * Time's-up is checked FIRST. Why: browsers pause or slow down timers (a sleeping laptop, a
     * background tab), so check() may not have run at the five-minute mark. If the first thing
     * that happens after a long pause is a mouse movement, recording it would restart the clock
     * and send a keep-alive - quietly handing the previous person's still-valid sign-in to whoever
     * touched the mouse. So if the deadline has already passed, go to the kiosk instead.
     */
    function noteActivity(force) {
        const now = Date.now();
        if (leaving) {
            return;
        }
        if (now - newestActivity() >= IDLE_MS) {
            openKiosk();
            return;
        }
        if (force !== true && now - lastActivity < ACTIVITY_THROTTLE_MS) {
            return;
        }
        lastActivity = now;
        try {
            window.localStorage.setItem(STORAGE_KEY, String(now));
        } catch (e) {
            // see newestActivity()
        }
        hideWarning();
        if (SIGNED_IN && KEEP_ALIVE_URL && now - lastPing >= KEEP_ALIVE_MS) {
            keepAlive();
        }
    }

    // "capture: true" so we also see events that don't bubble (scroll) or that a page stops;
    // "passive: true" promises we never block scrolling, so the page stays smooth.
    ['mousemove', 'mousedown', 'keydown', 'wheel', 'scroll', 'touchstart', 'input'].forEach((type) =>
        document.addEventListener(type, noteActivity, { capture: true, passive: true }));

    // ---- Keep the server session alive while active ---------------------------------------

    function keepAlive() {
        lastPing = Date.now();
        // redirect: 'manual' - if the sign-in has already ended (password changed, account
        // deactivated, server restarted), Spring answers with a redirect to the login page. We
        // don't want to follow it; we want to know it happened.
        fetch(KEEP_ALIVE_URL, { credentials: 'same-origin', cache: 'no-store', redirect: 'manual' })
            .then((response) => {
                if (response.type === 'opaqueredirect' || response.status === 401 || response.status === 403) {
                    openKiosk(); // already signed out on the server: go back to the kiosk now
                }
            })
            .catch(() => {
                // Network blip: ignore. The next activity tries again.
            });
    }

    // ---- The "Still there?" banner ---------------------------------------------------------

    const banner = document.createElement('div');
    banner.className = 'idle-warning';
    // A "polite" live region on one element that stays on the page: screen readers read the
    // banner when it appears and when it changes, but without interrupting the person the way
    // role="alert" would - which matters because the countdown changes every second.
    banner.setAttribute('aria-live', 'polite');
    banner.hidden = true;
    const bannerText = document.createElement('p');
    const stayButton = document.createElement('button');
    stayButton.type = 'button';
    stayButton.className = 'primary';
    stayButton.textContent = SIGNED_IN ? 'Stay signed in' : 'Stay on this page';
    // The click itself is activity (noteActivity runs first, via the document listener); this
    // makes sure the banner closes even if that click came within the one-second throttle.
    stayButton.addEventListener('click', () => noteActivity(true));
    banner.append(bannerText, stayButton);

    function showWarning(secondsLeft) {
        const when = secondsLeft + (secondsLeft === 1 ? ' second' : ' seconds');
        bannerText.textContent = SIGNED_IN
            ? 'Still there? For safety you will be signed out and the kiosk will open in ' + when + '.'
            : 'Still there? This page will go back to the kiosk in ' + when + '.';
        if (banner.hidden) {
            banner.hidden = false;
        }
    }

    function hideWarning() {
        banner.hidden = true;
    }

    // ---- Time's up -------------------------------------------------------------------------

    /**
     * Opens the kiosk page, which signs this browser out (KioskVisitSignOutFilter). location.replace
     * (rather than a normal link) keeps the admin page out of the Back button history.
     */
    function openKiosk() {
        if (leaving) {
            return;
        }
        leaving = true;
        hideWarning();
        window.location.replace(KIOSK_URL);
    }

    /** Runs every second: show/update/hide the banner, or leave when the time is up. */
    function check() {
        const idleFor = Date.now() - newestActivity();
        if (idleFor >= IDLE_MS) {
            openKiosk();
        } else if (idleFor >= IDLE_MS - WARNING_MS) {
            showWarning(Math.ceil((IDLE_MS - idleFor) / 1000));
        } else {
            hideWarning();
        }
    }

    function start() {
        // Tell the other admin tabs that opening this page was activity too.
        try {
            window.localStorage.setItem(STORAGE_KEY, String(lastActivity));
        } catch (e) {
            // see newestActivity()
        }
        document.body.appendChild(banner);
        setInterval(check, 1000);
    }

    // The script is loaded with "defer", so the page is normally ready already; be safe anyway.
    if (document.body) {
        start();
    } else {
        document.addEventListener('DOMContentLoaded', start);
    }
})();
