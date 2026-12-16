-- Test-only minimal legacy SQLite schema for legacy sqlite-profile @SpringBootTest startup.
-- TimerJobSchedule#load runs at startup and queries t_cron_task, so a test-local sqlite database needs this table.
CREATE TABLE IF NOT EXISTS t_cron_task (
    ID varchar(64) NOT NULL,
    job_name varchar(64) NOT NULL,
    cron_expr varchar(30) NOT NULL,
    job_desc varchar(200) DEFAULT NULL,
    job_class varchar(60) DEFAULT NULL,
    effect_flag varchar(1) NOT NULL,
    create_user varchar(20) DEFAULT NULL,
    create_time datetime NOT NULL,
    update_user varchar(20) DEFAULT NULL,
    update_time datetime NOT NULL,
    PRIMARY KEY (ID)
);

-- FreeMarkerTest queries t_data_dict through DataDictService#getDataDictList.
CREATE TABLE IF NOT EXISTS t_data_dict (
    id varchar(54) NOT NULL,
    name varchar(20) DEFAULT NULL,
    `desc` varchar(255) DEFAULT NULL,
    enum_name varchar(20) DEFAULT NULL,
    enum_desc varchar(255) DEFAULT NULL,
    remark varchar(255) DEFAULT NULL,
    PRIMARY KEY (id)
);
