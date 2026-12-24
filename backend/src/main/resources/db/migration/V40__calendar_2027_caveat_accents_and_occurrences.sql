-- --------------------------------------------------------------------------
-- Three repairs to the collection calendar.
--
-- 1. BLAINVILLE AND SAINTE-THERESE SAY WHAT THEIR 2027 DATES ARE. Neither
--    city's 2027 calendar has been read: the dates carry the 2026 rhythm on.
--    Boisbriand (V31) and Rosemere (V32) already say so; these two showed the
--    same kind of date as if it were printed.
-- 2. THE NOTES' FRENCH HAS ITS ACCENTS BACK. V36 did the sorting guide only.
-- 3. A GENERATED COLLECTION REMEMBERS WHICH OCCURRENCE IT IS, so that one an
--    administrator has moved is neither undone nor doubled by a rebuild.
-- --------------------------------------------------------------------------

-- 1. As in V31: every rule that runs past 1 January 2027 is split there.
create temporary table caveat_2027 as
select m.id as municipality_id,
       ' Prolongé au rythme du calendrier 2026 de la Ville en attendant celui de 2027; vérifiez sur ' || s.site || '.' as fr,
       ' Continued at the rhythm of the city''s 2026 calendar until the 2027 one is out; check on ' || s.site || '.' as en,
       '（按市政府 2026 年日历的节奏延续，2027 年日历公布前请在 ' || s.site || ' 核对。）' as zh
from municipality m
join (values ('blainville', 'blainville.ca'), ('sainte-therese', 'sainte-therese.ca')) as s(slug, site) on s.slug = m.slug;

-- Rules that only start in 2027 first, before the split adds more of them.
update collection_schedule_rule r
set note_fr = r.note_fr || c.fr, note_en = r.note_en || c.en, note_zh = r.note_zh || c.zh
from caveat_2027 c
where r.municipality_id = c.municipality_id and r.anchor_date > date '2027-01-01';

insert into collection_schedule_rule
(municipality_id, sector, collection_type, bin_color, anchor_date, interval_weeks, valid_until,
 generated_through, note_fr, note_en, note_zh, source_url, active)
select r.municipality_id, r.sector, r.collection_type, r.bin_color,
       r.anchor_date + 7 * r.interval_weeks
           * ceil((date '2027-01-02' - r.anchor_date)::numeric / (7 * r.interval_weeks))::integer,
       r.interval_weeks, r.valid_until, r.generated_through,
       r.note_fr || c.fr, r.note_en || c.en, r.note_zh || c.zh, r.source_url, r.active
from collection_schedule_rule r
join caveat_2027 c on c.municipality_id = r.municipality_id
where r.anchor_date <= date '2027-01-01'
  and (r.valid_until is null or r.valid_until > date '2027-01-01');

update collection_schedule_rule r
set valid_until = date '2027-01-01'
from caveat_2027 c
where r.municipality_id = c.municipality_id
  and r.anchor_date <= date '2027-01-01'
  and (r.valid_until is null or r.valid_until > date '2027-01-01');

update collection_event e
set note_fr = e.note_fr || c.fr, note_en = e.note_en || c.en, note_zh = e.note_zh || c.zh
from caveat_2027 c
where e.municipality_id = c.municipality_id
  and e.auto_generated = true
  and e.collection_date > date '2027-01-01';

drop table caveat_2027;

-- 2. Whole words only, each with one possible reading in these notes. "a" is
--    the preposition only between months and before an hour.
do $$
declare
    word text[];
begin
    foreach word slice 1 in array array[
        ['Matieres', 'Matières'], ['matieres', 'matières'], ['Dechets', 'Déchets'], ['dechets', 'déchets'],
        ['menageres', 'ménagères'], ['recuperables', 'récupérables'], ['residus', 'résidus'],
        ['excedentaires', 'excédentaires'], ['collectees', 'collectées'], ['prolongees', 'prolongées'],
        ['Prolonge', 'Prolongé'], ['verifiez', 'vérifiez'], ['journee', 'journée'], ['Frequence', 'Fréquence'],
        ['apres', 'après'], ['meme', 'même'], ['decembre', 'décembre'], ['Noel', 'Noël']
    ] loop
        update collection_schedule_rule set note_fr = regexp_replace(note_fr, '\m' || word[1] || '\M', word[2], 'g')
        where note_fr ~ ('\m' || word[1] || '\M');
        update collection_event set note_fr = regexp_replace(note_fr, '\m' || word[1] || '\M', word[2], 'g')
        where note_fr ~ ('\m' || word[1] || '\M');
        update collection_holiday set name_fr = regexp_replace(name_fr, '\m' || word[1] || '\M', word[2], 'g')
        where name_fr ~ ('\m' || word[1] || '\M');
    end loop;
end $$;

update collection_schedule_rule
set note_fr = regexp_replace(note_fr, '\m(avril|mai|décembre|décembre 2026) a (mars|avril|novembre)\M', '\1 à \2', 'g')
where note_fr ~ ' a (mars|avril|novembre)\M';
update collection_event
set note_fr = regexp_replace(note_fr, '\m(avril|mai|décembre|décembre 2026) a (mars|avril|novembre)\M', '\1 à \2', 'g')
where note_fr ~ ' a (mars|avril|novembre)\M';
update collection_event set note_fr = replace(note_fr, 'janvier a 7 h', 'janvier à 7 h')
where note_fr like '%janvier a 7 h%';

-- 3. The rule, and the day it was due before any holiday moved it. Kept when
--    an administrator edits the row, which is how a rebuild knows that this
--    occurrence is already on the calendar somewhere.
alter table collection_event add column rule_id bigint null references collection_schedule_rule (id) on delete set null;
alter table collection_event add column scheduled_date date null;

with match as (
    select distinct on (e.id) e.id as event_id, r.id as rule_id, due.day
    from collection_event e
    join collection_schedule_rule r
      on r.municipality_id = e.municipality_id and r.sector = e.sector and r.collection_type = e.collection_type
    cross join lateral (
        select e.collection_date as day, 0 as rank
        union all
        select h.holiday_date, 1 from collection_holiday h
        where h.municipality_id = e.municipality_id and h.active and h.holiday_date + h.shift_days = e.collection_date
    ) due
    where e.auto_generated = true
      and due.day >= r.anchor_date
      and (r.valid_until is null or due.day <= r.valid_until)
      and (due.day - r.anchor_date) % (7 * r.interval_weeks) = 0
    order by e.id, due.rank, r.id
)
update collection_event e set rule_id = match.rule_id, scheduled_date = match.day
from match where match.event_id = e.id;

create index idx_collection_event_occurrence on collection_event (rule_id, scheduled_date);
