-- --------------------------------------------------------------------------
-- Words for phrases the search can now match. The words, not the rules.
--
-- Until now a keyword with a function word in it ("essuie-tout", "tin can")
-- could never match: the question had lost the word and the keyword had not.
-- With both sides treated alike, two entries need words of their own.
--
-- Boisbriand, "tin can": it matched "Aerosol cans", which has the word in its
-- name, and went to the ecocentre. The recycling card lists only a bare
-- "can", so it gets the phrases residents type, as V34 did for Rosemere, and
-- the plural so that "can" by itself lands there too.
--
-- Blainville and Sainte-Therese, "essuie-tout souillé de produits de
-- nettoyage": "essuie-tout" now rightly counts for the clean or food-soiled
-- card, which outranked the one for paper towel with chemicals on it. That
-- one is garbage, never the brown bin, so it gets the phrases that set it
-- apart. Each names the towel: "produit de nettoyage" alone would send the
-- cleaning product itself to the black bin.
-- --------------------------------------------------------------------------

insert into sorting_item_keyword (item_id, language_code, keyword)
select i.id, 'en', k.keyword
from sorting_item i
join municipality m on m.id = i.municipality_id
cross join (values ('tin can'), ('food can'), ('soup can'), ('pop can'),
                   ('cans'), ('empty can')) as k(keyword)
where m.slug = 'boisbriand' and i.item_key = 'containers-and-packaging';

insert into sorting_item_keyword (item_id, language_code, keyword)
select i.id, 'fr', k.keyword
from sorting_item i
join municipality m on m.id = i.municipality_id
cross join (values ('essuie-tout produit de nettoyage'), ('essuie-tout produit chimique')) as k(keyword)
where m.slug in ('blainville', 'sainte-therese') and i.item_key = 'paper-towel-with-chemicals-on-it';
