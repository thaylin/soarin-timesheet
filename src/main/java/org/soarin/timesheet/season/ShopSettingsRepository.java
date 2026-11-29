package org.soarin.timesheet.season;

import org.springframework.data.jpa.repository.JpaRepository;

/** Database access for the single {@link ShopSettings} row. */
public interface ShopSettingsRepository extends JpaRepository<ShopSettings, Short> {
}
