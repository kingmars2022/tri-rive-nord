-- V38 left every existing row as "the resident chose this sector". For
-- Blainville that was wrong: registration put every account there without
-- asking, on 'north' at first and on the town's first sector, 'south', once
-- there were four towns, and from then on the settings page's saves were
-- refused. A stored sector says nothing about whether anybody chose it.
--
-- So all of them become guesses. Some were real choices and nothing in the
-- row tells those apart; their residents are asked once and confirm with one
-- click, which costs less than showing the others another street's days.
--
-- Other towns are left alone: registration never put anybody there by itself.
update user_preference
set sector_assumed = true
where municipality_id = (select id from municipality where slug = 'blainville')
  and sector in ('north', 'south');
