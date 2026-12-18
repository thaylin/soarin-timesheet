/*
 * Kiosk team banner: "SOARIN · Team 1234" plus the team logo, and the banner colours.
 *
 * The kiosk page (index.html) is a plain static file, so it can't have the team settings written
 * into it by the server. Instead this script asks GET branding/info (BrandingController) for them
 * and fills in the <header id="banner">. It's a separate file from kiosk.js on purpose: the
 * scanning code stays untouched by branding changes.
 *
 * Kiosk computers keep the page open for days, so it asks again every REFRESH_MS. When an admin
 * changes the name, number, logo or colours in Admin > Settings, the kiosk follows within that
 * time without anyone touching it.
 *
 * Safety notes for maintainers:
 *   - textContent (never innerHTML) for the team name, so it's always shown as text.
 *   - The URLs come from our own server and are relative (no leading "/"), like kiosk.js uses.
 *   - Nothing here is private: it's the same banner everyone in the shop can see.
 */
(function () {
    'use strict';

    /** How often to re-check the team settings, in milliseconds (1 minute). */
    const REFRESH_MS = 60000;

    /** The page title after the team name, e.g. "SOARIN · Shop Sign In / Sign Out". */
    const TITLE = 'Shop Sign In / Sign Out';

    const banner = document.getElementById('banner');
    const nameLine = document.getElementById('banner-name');
    const logo = document.getElementById('banner-logo');
    const theme = document.getElementById('theme-css');

    /** Shows the settings. `info` has the shape of BrandingController.BrandingInfo. */
    function apply(info) {
        nameLine.textContent = info.banner || '';
        document.title = info.teamName ? info.teamName + ' · ' + TITLE : TITLE;

        // Only touch the logo / stylesheet when they actually changed - setting the same URL again
        // would make the browser download it again every minute.
        if (info.logoUrl) {
            if (logo.getAttribute('src') !== info.logoUrl) {
                logo.setAttribute('src', info.logoUrl);
            }
            logo.hidden = false;
        } else {
            logo.hidden = true;
            logo.removeAttribute('src');
        }
        if (info.themeUrl && theme.getAttribute('href') !== info.themeUrl) {
            theme.setAttribute('href', info.themeUrl);
        }
        banner.hidden = !info.banner;
    }

    async function refresh() {
        try {
            const response = await fetch('branding/info', {
                headers: { 'Accept': 'application/json' },
                cache: 'no-store'
            });
            if (response.ok) {
                apply(await response.json());
            }
        } catch (networkError) {
            // Server unreachable: keep showing what we had. kiosk.js tells the student if a scan fails.
        }
    }

    refresh();
    setInterval(refresh, REFRESH_MS);
})();
